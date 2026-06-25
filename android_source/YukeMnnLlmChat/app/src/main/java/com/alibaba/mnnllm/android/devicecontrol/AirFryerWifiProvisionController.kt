package com.alibaba.mnnllm.android.devicecontrol

import android.Manifest
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.Window
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.alibaba.mnnllm.android.R
import com.google.zxing.integration.android.IntentIntegrator
import com.google.zxing.integration.android.IntentResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class AirFryerWifiProvisionController(
    private val activity: AppCompatActivity,
    private val logTag: String
) {
    private var qrScanTarget: WifiQrScanTarget? = null
    private var dialogState: WifiProvisionDialogState? = null
    private var prerequisiteMessage: String? = null

    private enum class WifiQrScanTarget {
        DEVICE,
        HOME_WIFI
    }

    private data class WifiProvisionDialogState(
        val ssidInput: EditText,
        val passwordInput: EditText,
        val hostInput: EditText,
        val statusText: TextView,
        val deviceActionButton: Button,
        var deviceQr: AirFryerProvisionQr? = null,
        var hotspotSession: WifiProvisionHotspotSession? = null
    )

    fun showDialog() {
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val dialogView = activity.layoutInflater.inflate(R.layout.dialog_air_fryer_wifi_provision, null)
        dialog.setContentView(dialogView)
        dialog.setCanceledOnTouchOutside(true)

        val ssidInput = dialogView.findViewById<EditText>(R.id.et_wifi_ssid)
        val passwordInput = dialogView.findViewById<EditText>(R.id.et_wifi_password)
        val hostInput = dialogView.findViewById<EditText>(R.id.et_device_host)
        val statusText = dialogView.findViewById<TextView>(R.id.tv_wifi_provision_status)
        val scanDeviceButton = dialogView.findViewById<Button>(R.id.btn_scan_device_qr)
        val scanHomeWifiButton = dialogView.findViewById<Button>(R.id.btn_scan_home_wifi_qr)
        val testButton = dialogView.findViewById<Button>(R.id.btn_device_test)
        val cancelButton = dialogView.findViewById<Button>(R.id.btn_wifi_cancel)
        val confirmButton = dialogView.findViewById<Button>(R.id.btn_wifi_confirm)

        hostInput.setText(AirFryerDeviceConfig.getDeviceHost(activity))
        dialogState = WifiProvisionDialogState(
            ssidInput = ssidInput,
            passwordInput = passwordInput,
            hostInput = hostInput,
            statusText = statusText,
            deviceActionButton = testButton
        )
        dialog.setOnDismissListener {
            if (dialogState?.ssidInput == ssidInput) {
                release()
            }
        }

        scanDeviceButton.setOnClickListener {
            qrScanTarget = WifiQrScanTarget.DEVICE
            startWifiQrScan(activity.getString(R.string.air_fryer_scan_device_prompt))
        }

        scanHomeWifiButton.setOnClickListener {
            qrScanTarget = WifiQrScanTarget.HOME_WIFI
            startWifiQrScan(activity.getString(R.string.air_fryer_scan_home_wifi_prompt))
        }

        testButton.setOnClickListener {
            val state = dialogState
            val deviceQr = state?.deviceQr
            if (state != null && deviceQr != null) {
                openDeviceHotspotSettings(state, deviceQr)
                return@setOnClickListener
            }
            val host = hostInput.text.toString().trim()
            if (host.isNotEmpty()) {
                AirFryerDeviceConfig.setDeviceHost(activity, host)
            }
            activity.lifecycleScope.launch {
                testButton.isEnabled = false
                val result = DeviceControlExecutor(activity).ping()
                testButton.isEnabled = true
                val message = if (result.isSuccess) {
                    hostInput.setText(AirFryerDeviceConfig.getDeviceHost(activity))
                    activity.getString(R.string.air_fryer_device_connected)
                } else {
                    activity.getString(R.string.air_fryer_device_connect_failed)
                }
                Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
            }
        }

        cancelButton.setOnClickListener {
            dialog.dismiss()
        }

        confirmButton.setOnClickListener {
            val ssid = ssidInput.text.toString().trim()
            val password = passwordInput.text.toString()
            if (ssid.isEmpty()) {
                Toast.makeText(activity, R.string.air_fryer_wifi_ssid_empty, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            activity.lifecycleScope.launch {
                confirmButton.isEnabled = false
                val result = AirFryerProvisionNetwork.configureWifi(
                    activity,
                    dialogState?.deviceQr,
                    dialogState?.hotspotSession,
                    ssid,
                    password
                )
                confirmButton.isEnabled = true
                val message = if (result.success) {
                    dialog.dismiss()
                    activity.getString(R.string.air_fryer_wifi_provision_success)
                } else {
                    activity.getString(R.string.air_fryer_wifi_provision_failed, result.message)
                }
                Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
            }
        }

        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.CENTER)
            val width = (activity.resources.displayMetrics.widthPixels * 0.82f).toInt()
            setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT)
        }
    }

    fun handleActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        val scanResult = IntentIntegrator.parseActivityResult(requestCode, resultCode, data)
        if (scanResult != null && qrScanTarget != null) {
            handleWifiQrScanResult(scanResult)
            return true
        }
        return false
    }

    fun handleRequestPermissionsResult(requestCode: Int, grantResults: IntArray): Boolean {
        if (requestCode != REQUEST_WIFI_PROVISION_PERMISSION) {
            return false
        }
        val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        val message = if (granted) {
            R.string.air_fryer_wifi_permission_granted
        } else {
            R.string.air_fryer_wifi_permission_denied
        }
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
        val state = dialogState
        val deviceQr = state?.deviceQr
        if (state != null && deviceQr != null) {
            if (granted && state.hotspotSession == null) {
                beginDeviceHotspotConnection(state, deviceQr)
            } else if (!granted) {
                state.statusText.text = getHotspotManualHint(deviceQr)
            }
        }
        return true
    }

    fun updateManualConnectionState() {
        val state = dialogState ?: return
        val deviceQr = state.deviceQr ?: return
        if (state.hotspotSession != null) {
            return
        }
        val wifiManager = activity.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val ssid = wifiManager.connectionInfo?.ssid
            ?.trim()
            ?.removePrefix("\"")
            ?.removeSuffix("\"")
            .orEmpty()
        if (ssid == deviceQr.apSsid) {
            state.statusText.text = activity.getString(R.string.air_fryer_hotspot_connected)
        }
    }

    fun release() {
        dialogState?.hotspotSession?.close()
        dialogState = null
        qrScanTarget = null
    }

    private fun startWifiQrScan(prompt: String) {
        IntentIntegrator(activity).apply {
            setOrientationLocked(false)
            setPrompt(prompt)
            setBeepEnabled(false)
            setBarcodeImageEnabled(false)
        }.initiateScan()
    }

    private fun ensureWifiProvisionPermission(): Boolean {
        prerequisiteMessage = null
        val permission = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> Manifest.permission.NEARBY_WIFI_DEVICES
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.M -> Manifest.permission.ACCESS_FINE_LOCATION
            else -> return true
        }
        if (activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
            return ensureWifiProvisionLocationEnabled()
        }
        activity.requestPermissions(
            arrayOf(permission),
            REQUEST_WIFI_PROVISION_PERMISSION
        )
        Toast.makeText(activity, R.string.air_fryer_wifi_permission_requesting, Toast.LENGTH_LONG).show()
        return false
    }

    private fun ensureWifiProvisionLocationEnabled(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return true
        }
        val locationManager = activity.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val enabled = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            locationManager.isLocationEnabled
        } else {
            Settings.Secure.getInt(
                activity.contentResolver,
                Settings.Secure.LOCATION_MODE,
                Settings.Secure.LOCATION_MODE_OFF
            ) != Settings.Secure.LOCATION_MODE_OFF
        }
        if (enabled) {
            return true
        }
        val message = activity.getString(R.string.air_fryer_wifi_location_required)
        prerequisiteMessage = message
        dialogState?.statusText?.text = message
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
        activity.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        return false
    }

    private fun handleWifiQrScanResult(scanResult: IntentResult) {
        val state = dialogState
        val target = qrScanTarget
        qrScanTarget = null
        if (state == null || target == null) {
            return
        }

        when (target) {
            WifiQrScanTarget.DEVICE -> {
                val deviceQr = WifiProvisionQrParser.parseDeviceQr(scanResult.contents)
                if (deviceQr == null) {
                    state.statusText.setText(R.string.air_fryer_scan_device_invalid)
                    Toast.makeText(activity, R.string.air_fryer_scan_device_invalid, Toast.LENGTH_SHORT).show()
                    return
                }
                state.deviceQr = deviceQr
                state.hotspotSession?.close()
                state.hotspotSession = null
                state.hostInput.setText(deviceQr.hostPort)
                state.deviceActionButton.setText(R.string.air_fryer_open_hotspot_settings)
                if (deviceQr.apPassword.isBlank()) {
                    state.statusText.text = getHotspotSettingsHint(deviceQr)
                } else {
                    state.statusText.text = activity.getString(R.string.air_fryer_scan_device_success, deviceQr.apSsid)
                    activity.lifecycleScope.launch {
                        delay(800)
                        if (dialogState === state && state.deviceQr == deviceQr) {
                            beginDeviceHotspotConnection(state, deviceQr)
                        }
                    }
                }
            }
            WifiQrScanTarget.HOME_WIFI -> {
                val homeWifi = WifiProvisionQrParser.parseHomeWifiQr(scanResult.contents)
                if (homeWifi == null) {
                    state.statusText.setText(R.string.air_fryer_scan_home_wifi_invalid)
                    Toast.makeText(activity, R.string.air_fryer_scan_home_wifi_invalid, Toast.LENGTH_SHORT).show()
                    return
                }
                state.ssidInput.setText(homeWifi.ssid)
                state.passwordInput.setText(homeWifi.password)
                state.statusText.text = activity.getString(R.string.air_fryer_scan_home_wifi_success, homeWifi.ssid)
            }
        }
    }

    private fun openDeviceHotspotSettings(
        state: WifiProvisionDialogState,
        deviceQr: AirFryerProvisionQr
    ) {
        val message = getHotspotSettingsHint(deviceQr)
        state.statusText.text = message
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
        activity.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
    }

    private fun beginDeviceHotspotConnection(
        state: WifiProvisionDialogState,
        deviceQr: AirFryerProvisionQr
    ) {
        if (!ensureWifiProvisionPermission()) {
            state.statusText.text = prerequisiteMessage ?: getHotspotManualHint(deviceQr)
            return
        }

        state.statusText.text = activity.getString(R.string.air_fryer_hotspot_connecting, deviceQr.apSsid)
        activity.lifecycleScope.launch {
            Log.d(logTag, "Starting hotspot request for ${deviceQr.apSsid}")
            val result = AirFryerProvisionNetwork.connectToDeviceHotspot(activity, deviceQr)
            Log.d(logTag, "Hotspot request result success=${result.success}, message=${result.message}")
            if (dialogState !== state || state.deviceQr != deviceQr) {
                result.session?.close()
                return@launch
            }
            if (result.success) {
                state.hotspotSession?.close()
                state.hotspotSession = result.session
                state.statusText.text = activity.getString(R.string.air_fryer_hotspot_connected)
            } else {
                state.hotspotSession = null
                val message = when (result.message) {
                    "device_hotspot_manual_connect_required",
                    "device_hotspot_unavailable" -> getHotspotManualHint(deviceQr)
                    else -> getHotspotFailedHint(deviceQr, result.message)
                }
                state.statusText.text = message
                Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun getHotspotManualHint(deviceQr: AirFryerProvisionQr): String {
        return if (deviceQr.apPassword.isBlank()) {
            activity.getString(R.string.air_fryer_hotspot_manual_hint_open, deviceQr.apSsid)
        } else {
            activity.getString(
                R.string.air_fryer_hotspot_manual_hint,
                deviceQr.apSsid,
                deviceQr.apPassword
            )
        }
    }

    private fun getHotspotFailedHint(deviceQr: AirFryerProvisionQr, reason: String): String {
        return if (deviceQr.apPassword.isBlank()) {
            activity.getString(
                R.string.air_fryer_hotspot_connect_failed_open,
                reason,
                deviceQr.apSsid
            )
        } else {
            activity.getString(
                R.string.air_fryer_hotspot_connect_failed,
                reason,
                deviceQr.apSsid,
                deviceQr.apPassword
            )
        }
    }

    private fun getHotspotSettingsHint(deviceQr: AirFryerProvisionQr): String {
        return if (deviceQr.apPassword.isBlank()) {
            activity.getString(R.string.air_fryer_open_hotspot_settings_hint_open, deviceQr.apSsid)
        } else {
            activity.getString(
                R.string.air_fryer_open_hotspot_settings_hint,
                deviceQr.apSsid,
                deviceQr.apPassword
            )
        }
    }

    companion object {
        private const val REQUEST_WIFI_PROVISION_PERMISSION = 52019
    }
}
