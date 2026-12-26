package io.nekohasekai.sagernet.ui

import android.app.Activity
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.VpnService
import android.os.Build.VERSION.SDK_INT
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContract
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.getSystemService
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.broadcastReceiver

class VpnRequestActivity : AppCompatActivity() {
    private var receiver: BroadcastReceiver? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (getSystemService<KeyguardManager>()!!.isKeyguardLocked) {
            receiver = broadcastReceiver { _, _ -> connect.launch(null) }
            if (SDK_INT >= 33) {
                registerReceiver(
                    receiver,
                    IntentFilter(Intent.ACTION_USER_PRESENT),
                    Context.RECEIVER_EXPORTED
                )
            } else {
                registerReceiver(receiver, IntentFilter(Intent.ACTION_USER_PRESENT))
            }
        } else connect.launch(null)
    }

    private val connect = registerForActivityResult(StartService()) {
        if (it) Toast.makeText(this, R.string.vpn_permission_denied, Toast.LENGTH_LONG).show()
        finish()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (receiver != null) unregisterReceiver(receiver)
    }

    class StartService : ActivityResultContract<Void?, Boolean>() {
        private var cachedIntent: Intent? = null
        private var appContext: Context? = null

        override fun getSynchronousResult(
            context: Context,
            input: Void?,
        ): SynchronousResult<Boolean>? {
            appContext = context.applicationContext
            if (DataStore.serviceMode == Key.MODE_VPN) {
                VpnService.prepare(context)?.let { intent ->
                    cachedIntent = intent
                    return null
                }
                Logs.i("VPN permission already granted; starting VPN service")
            }
            SagerNet.startService()
            return SynchronousResult(false)
        }

        override fun createIntent(context: Context, input: Void?) =
            cachedIntent?.also { cachedIntent = null }
                ?: throw IllegalStateException("VPN permission request intent is missing")

        override fun parseResult(resultCode: Int, intent: Intent?): Boolean {
            val context = appContext
            if (context == null) {
                Logs.e("Cannot verify VPN permission after consent: application context is missing")
                return true
            }
            if (DataStore.serviceMode != Key.MODE_VPN) {
                SagerNet.startService()
                return false
            }
            val permissionStillRequired = try {
                VpnService.prepare(context) != null
            } catch (error: Exception) {
                Logs.e("Failed to re-check VPN permission after consent", error)
                true
            }
            return if (!permissionStillRequired) {
                Logs.i("VPN permission verified after consent (resultCode=$resultCode); starting VPN service")
                SagerNet.startService()
                false
            } else {
                Logs.e("VPN permission was not granted (resultCode=$resultCode, intent=$intent)")
                true
            }
        }
    }


}
