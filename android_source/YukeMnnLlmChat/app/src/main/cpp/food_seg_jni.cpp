#include <jni.h>
#include <android/bitmap.h>
#include <android/log.h>

#include <algorithm>
#include <cmath>
#include <cstring>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#include "MNN/Interpreter.hpp"
#include "MNN/Tensor.hpp"

namespace {

constexpr int kInputSize = 768;
constexpr int kNumClasses = 16;
constexpr int kNumMask = 32;
constexpr int kMaskSize = 192;
constexpr int kNumCandidates = 12096;
constexpr float kConfThreshold = 0.25f;
constexpr float kNmsThreshold = 0.45f;

struct Detection {
    int classIndex = -1;
    int candidateIndex = -1;
    float score = 0.0f;
    float x1 = 0.0f;
    float y1 = 0.0f;
    float x2 = 0.0f;
    float y2 = 0.0f;
};

struct ModelState {
    std::string path;
    std::shared_ptr<MNN::Interpreter> net;
    MNN::Session* session = nullptr;
};

std::mutex gMutex;
ModelState gState;

float sigmoid(float value) {
    if (value >= 0.0f) {
        const float z = std::exp(-value);
        return 1.0f / (1.0f + z);
    }
    const float z = std::exp(value);
    return z / (1.0f + z);
}

float intersectionOverUnion(const Detection& a, const Detection& b) {
    const float x1 = std::max(a.x1, b.x1);
    const float y1 = std::max(a.y1, b.y1);
    const float x2 = std::min(a.x2, b.x2);
    const float y2 = std::min(a.y2, b.y2);
    const float w = std::max(0.0f, x2 - x1);
    const float h = std::max(0.0f, y2 - y1);
    const float inter = w * h;
    const float areaA = std::max(0.0f, a.x2 - a.x1) * std::max(0.0f, a.y2 - a.y1);
    const float areaB = std::max(0.0f, b.x2 - b.x1) * std::max(0.0f, b.y2 - b.y1);
    const float denom = areaA + areaB - inter;
    return denom <= 0.0f ? 0.0f : inter / denom;
}

bool ensureSession(const std::string& modelPath) {
    if (gState.net && gState.session && gState.path == modelPath) {
        return true;
    }
    gState = ModelState{};
    auto* rawNet = MNN::Interpreter::createFromFile(modelPath.c_str());
    if (rawNet == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, "FoodSegJNI", "Failed to load model: %s", modelPath.c_str());
        return false;
    }
    gState.net.reset(rawNet, MNN::Interpreter::destroy);
    MNN::ScheduleConfig config;
    config.type = MNN_FORWARD_CPU;
    config.numThread = 4;
    gState.session = gState.net->createSession(config);
    if (gState.session == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, "FoodSegJNI", "Failed to create session");
        gState = ModelState{};
        return false;
    }
    auto* input = gState.net->getSessionInput(gState.session, "images");
    if (input == nullptr) {
        input = gState.net->getSessionInput(gState.session, nullptr);
    }
    if (input == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, "FoodSegJNI", "Failed to get input tensor");
        gState = ModelState{};
        return false;
    }
    gState.net->resizeTensor(input, {1, 3, kInputSize, kInputSize});
    gState.net->resizeSession(gState.session);
    gState.path = modelPath;
    return true;
}

bool bitmapToInput(JNIEnv* env, jobject bitmap, std::vector<float>& input, float& scale, int& padX, int& padY, int& resizedW, int& resizedH) {
    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) {
        return false;
    }
    if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) {
        __android_log_print(ANDROID_LOG_ERROR, "FoodSegJNI", "Bitmap must be ARGB_8888/RGBA_8888");
        return false;
    }

    void* rawPixels = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &rawPixels) != ANDROID_BITMAP_RESULT_SUCCESS) {
        return false;
    }

    const int width = static_cast<int>(info.width);
    const int height = static_cast<int>(info.height);
    scale = std::min(static_cast<float>(kInputSize) / static_cast<float>(width),
                     static_cast<float>(kInputSize) / static_cast<float>(height));
    resizedW = std::max(1, static_cast<int>(std::round(width * scale)));
    resizedH = std::max(1, static_cast<int>(std::round(height * scale)));
    padX = (kInputSize - resizedW) / 2;
    padY = (kInputSize - resizedH) / 2;

    input.assign(3 * kInputSize * kInputSize, 114.0f / 255.0f);
    const auto* base = static_cast<const uint8_t*>(rawPixels);
    const int stride = static_cast<int>(info.stride);
    const int plane = kInputSize * kInputSize;
    for (int y = 0; y < resizedH; ++y) {
        const int dstY = padY + y;
        const int srcY = std::min(height - 1, static_cast<int>(y / scale));
        const auto* row = base + srcY * stride;
        for (int x = 0; x < resizedW; ++x) {
            const int dstX = padX + x;
            const int srcX = std::min(width - 1, static_cast<int>(x / scale));
            const auto* pixel = row + srcX * 4;
            const float r = static_cast<float>(pixel[0]) / 255.0f;
            const float g = static_cast<float>(pixel[1]) / 255.0f;
            const float b = static_cast<float>(pixel[2]) / 255.0f;
            const int offset = dstY * kInputSize + dstX;
            input[offset] = r;
            input[plane + offset] = g;
            input[2 * plane + offset] = b;
        }
    }

    AndroidBitmap_unlockPixels(env, bitmap);
    return true;
}

std::vector<Detection> decodeDetections(const float* output) {
    std::vector<Detection> detections;
    detections.reserve(256);
    for (int i = 0; i < kNumCandidates; ++i) {
        float bestScore = 0.0f;
        int bestClass = -1;
        for (int c = 0; c < kNumClasses; ++c) {
            const float score = output[(4 + c) * kNumCandidates + i];
            if (score > bestScore) {
                bestScore = score;
                bestClass = c;
            }
        }
        if (bestScore < kConfThreshold) {
            continue;
        }
        const float cx = output[i];
        const float cy = output[kNumCandidates + i];
        const float w = output[2 * kNumCandidates + i];
        const float h = output[3 * kNumCandidates + i];
        Detection det;
        det.classIndex = bestClass;
        det.candidateIndex = i;
        det.score = bestScore;
        det.x1 = std::clamp(cx - w * 0.5f, 0.0f, static_cast<float>(kInputSize));
        det.y1 = std::clamp(cy - h * 0.5f, 0.0f, static_cast<float>(kInputSize));
        det.x2 = std::clamp(cx + w * 0.5f, 0.0f, static_cast<float>(kInputSize));
        det.y2 = std::clamp(cy + h * 0.5f, 0.0f, static_cast<float>(kInputSize));
        if (det.x2 > det.x1 && det.y2 > det.y1) {
            detections.push_back(det);
        }
    }
    std::sort(detections.begin(), detections.end(), [](const Detection& a, const Detection& b) {
        return a.score > b.score;
    });

    std::vector<Detection> kept;
    kept.reserve(32);
    for (const auto& det : detections) {
        bool suppress = false;
        for (const auto& keptDet : kept) {
            if (det.classIndex == keptDet.classIndex && intersectionOverUnion(det, keptDet) > kNmsThreshold) {
                suppress = true;
                break;
            }
        }
        if (!suppress) {
            kept.push_back(det);
            if (kept.size() >= 32) {
                break;
            }
        }
    }
    return kept;
}

float computeUnionMaskPercent(
    const std::vector<Detection>& detections,
    const float* output0,
    const float* proto,
    int padX,
    int padY,
    int resizedW,
    int resizedH,
    float& maskPixels,
    float& totalPixels,
    int& usedDetections
) {
    maskPixels = 0.0f;
    totalPixels = 0.0f;
    usedDetections = 0;
    if (detections.empty()) {
        return 0.0f;
    }

    const float stride = static_cast<float>(kInputSize) / static_cast<float>(kMaskSize);
    const float validX1 = static_cast<float>(padX) / stride;
    const float validY1 = static_cast<float>(padY) / stride;
    const float validX2 = static_cast<float>(padX + resizedW) / stride;
    const float validY2 = static_cast<float>(padY + resizedH) / stride;
    const int validXi1 = std::max(0, static_cast<int>(std::floor(validX1)));
    const int validYi1 = std::max(0, static_cast<int>(std::floor(validY1)));
    const int validXi2 = std::min(kMaskSize, static_cast<int>(std::ceil(validX2)));
    const int validYi2 = std::min(kMaskSize, static_cast<int>(std::ceil(validY2)));
    const int maskPlane = kMaskSize * kMaskSize;

    std::vector<uint8_t> unionMask(maskPlane, 0);
    for (const auto& det : detections) {
        if (usedDetections >= 32) {
            break;
        }

        const float boxX1 = std::max(det.x1 / stride, validX1);
        const float boxY1 = std::max(det.y1 / stride, validY1);
        const float boxX2 = std::min(det.x2 / stride, validX2);
        const float boxY2 = std::min(det.y2 / stride, validY2);
        const int xStart = std::max(validXi1, static_cast<int>(std::floor(boxX1)));
        const int yStart = std::max(validYi1, static_cast<int>(std::floor(boxY1)));
        const int xEnd = std::min(validXi2, static_cast<int>(std::ceil(boxX2)));
        const int yEnd = std::min(validYi2, static_cast<int>(std::ceil(boxY2)));
        if (xEnd <= xStart || yEnd <= yStart) {
            continue;
        }

        std::vector<float> coeff(kNumMask);
        for (int c = 0; c < kNumMask; ++c) {
            coeff[c] = output0[(4 + kNumClasses + c) * kNumCandidates + det.candidateIndex];
        }

        ++usedDetections;
        for (int y = yStart; y < yEnd; ++y) {
            const float py = static_cast<float>(y) + 0.5f;
            if (py < boxY1 || py >= boxY2) {
                continue;
            }
            for (int x = xStart; x < xEnd; ++x) {
                const float px = static_cast<float>(x) + 0.5f;
                if (px < boxX1 || px >= boxX2) {
                    continue;
                }
                const int idx = y * kMaskSize + x;
                float logit = 0.0f;
                for (int c = 0; c < kNumMask; ++c) {
                    logit += coeff[c] * proto[c * maskPlane + idx];
                }
                if (sigmoid(logit) > 0.5f) {
                    unionMask[idx] = 1;
                }
            }
        }
    }

    for (int y = validYi1; y < validYi2; ++y) {
        const float py = static_cast<float>(y) + 0.5f;
        if (py < validY1 || py >= validY2) {
            continue;
        }
        for (int x = validXi1; x < validXi2; ++x) {
            const float px = static_cast<float>(x) + 0.5f;
            if (px < validX1 || px >= validX2) {
                continue;
            }
            ++totalPixels;
            const int idx = y * kMaskSize + x;
            if (unionMask[idx] != 0) {
                ++maskPixels;
            }
        }
    }

    if (usedDetections == 0) {
        const auto& det = detections.front();
        std::vector<float> coeff(kNumMask);
        for (int c = 0; c < kNumMask; ++c) {
            coeff[c] = output0[(4 + kNumClasses + c) * kNumCandidates + det.candidateIndex];
        }
        const float boxX1 = det.x1 / stride;
        const float boxY1 = det.y1 / stride;
        const float boxX2 = det.x2 / stride;
        const float boxY2 = det.y2 / stride;
        for (int y = validYi1; y < validYi2; ++y) {
            const float py = static_cast<float>(y) + 0.5f;
            if (py < boxY1 || py >= boxY2) {
                continue;
            }
            for (int x = validXi1; x < validXi2; ++x) {
                const float px = static_cast<float>(x) + 0.5f;
                if (px < boxX1 || px >= boxX2) {
                    continue;
                }
                const int idx = y * kMaskSize + x;
                float logit = 0.0f;
                for (int c = 0; c < kNumMask; ++c) {
                    logit += coeff[c] * proto[c * maskPlane + idx];
                }
                if (sigmoid(logit) > 0.5f && unionMask[idx] == 0) {
                    unionMask[idx] = 1;
                    ++maskPixels;
                }
            }
        }
        usedDetections = 1;
    }

    if (totalPixels <= 0.0f) {
        totalPixels = 0.0f;
        maskPixels = 0.0f;
        for (int y = validYi1; y < validYi2; ++y) {
            for (int x = validXi1; x < validXi2; ++x) {
                ++totalPixels;
                const int idx = y * kMaskSize + x;
                if (unionMask[idx] != 0) {
                    ++maskPixels;
                }
            }
        }
    }

    if (totalPixels <= 0.0f) {
        return 0.0f;
    }
    return std::clamp(maskPixels * 100.0f / totalPixels, 0.0f, 100.0f);
}

float computeMaskPercent(
    const Detection& det,
    const float* output0,
    const float* proto,
    int padX,
    int padY,
    int resizedW,
    int resizedH,
    float& maskPixels,
    float& totalPixels
) {
    std::vector<Detection> singleDetection = {det};
    int usedDetections = 0;
    return computeUnionMaskPercent(
        singleDetection,
        output0,
        proto,
        padX,
        padY,
        resizedW,
        resizedH,
        maskPixels,
        totalPixels,
        usedDetections
    );
}

}  // namespace

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_alibaba_mnnllm_android_MNN_nativeDetectFoodSeg(JNIEnv* env, jobject, jstring modelPath, jobject bitmap) {
    const char* modelChars = env->GetStringUTFChars(modelPath, nullptr);
    if (modelChars == nullptr) {
        return nullptr;
    }
    const std::string path(modelChars);
    env->ReleaseStringUTFChars(modelPath, modelChars);

    std::lock_guard<std::mutex> lock(gMutex);
    if (!ensureSession(path)) {
        return nullptr;
    }

    std::vector<float> inputData;
    float scale = 1.0f;
    int padX = 0;
    int padY = 0;
    int resizedW = kInputSize;
    int resizedH = kInputSize;
    if (!bitmapToInput(env, bitmap, inputData, scale, padX, padY, resizedW, resizedH)) {
        return nullptr;
    }

    auto* input = gState.net->getSessionInput(gState.session, "images");
    if (input == nullptr) {
        input = gState.net->getSessionInput(gState.session, nullptr);
    }
    MNN::Tensor inputHost(input, MNN::Tensor::CAFFE);
    std::memcpy(inputHost.host<float>(), inputData.data(), inputData.size() * sizeof(float));
    input->copyFromHostTensor(&inputHost);

    gState.net->runSession(gState.session);

    auto* output0 = gState.net->getSessionOutput(gState.session, "output0");
    auto* output1 = gState.net->getSessionOutput(gState.session, "output1");
    if (output0 == nullptr || output1 == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, "FoodSegJNI", "Missing YOLO output tensors");
        return nullptr;
    }
    MNN::Tensor output0Host(output0, MNN::Tensor::CAFFE);
    MNN::Tensor output1Host(output1, MNN::Tensor::CAFFE);
    output0->copyToHostTensor(&output0Host);
    output1->copyToHostTensor(&output1Host);

    const float* detData = output0Host.host<float>();
    const float* protoData = output1Host.host<float>();
    if (detData == nullptr || protoData == nullptr) {
        return nullptr;
    }

    const auto detections = decodeDetections(detData);
    if (detections.empty()) {
        return nullptr;
    }
    const auto& best = detections.front();
    float maskPixels = 0.0f;
    float totalPixels = 0.0f;
    int usedDetections = 0;
    const float percent = computeUnionMaskPercent(
        detections,
        detData,
        protoData,
        padX,
        padY,
        resizedW,
        resizedH,
        maskPixels,
        totalPixels,
        usedDetections
    );

    __android_log_print(
        ANDROID_LOG_DEBUG,
        "FoodSegJNI",
        "union percent=%.2f rounded=%.0f mask=%.0f total=%.0f detections=%zu used=%d bestClass=%d bestScore=%.4f",
        percent,
        std::round(percent),
        maskPixels,
        totalPixels,
        detections.size(),
        usedDetections,
        best.classIndex,
        best.score
    );

    jfloat values[10] = {
        static_cast<jfloat>(best.classIndex),
        static_cast<jfloat>(best.score),
        static_cast<jfloat>(std::round(percent)),
        static_cast<jfloat>(maskPixels),
        static_cast<jfloat>(totalPixels),
        static_cast<jfloat>(best.x1),
        static_cast<jfloat>(best.y1),
        static_cast<jfloat>(best.x2),
        static_cast<jfloat>(best.y2),
        static_cast<jfloat>(usedDetections)
    };
    jfloatArray result = env->NewFloatArray(10);
    if (result == nullptr) {
        return nullptr;
    }
    env->SetFloatArrayRegion(result, 0, 10, values);
    return result;
}
