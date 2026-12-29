package io.nekohasekai.sagernet.ui

import android.app.Activity
import android.os.Build
import android.util.Log
import ru.rustore.sdk.appupdate.listener.InstallStateUpdateListener
import ru.rustore.sdk.appupdate.manager.RuStoreAppUpdateManager
import ru.rustore.sdk.appupdate.manager.factory.RuStoreAppUpdateManagerFactory
import ru.rustore.sdk.appupdate.model.AppUpdateOptions
import ru.rustore.sdk.appupdate.model.AppUpdateType
import ru.rustore.sdk.appupdate.model.InstallStatus
import ru.rustore.sdk.appupdate.model.UpdateAvailability

/**
 * Isolated integration for RuStore in-app updates.
 * It does not participate in VPN, CloudNode API, or advertising flows.
 */
class CloudNodeRuStoreSdk(private val activity: Activity) {

    private val updateManager: RuStoreAppUpdateManager by lazy {
        RuStoreAppUpdateManagerFactory.create(activity.applicationContext)
    }
    private var updateCheckStarted = false
    private var updateListenerRegistered = false
    private var updateCompletionStarted = false

    private val installStateListener = InstallStateUpdateListener { state ->
        if (state.installStatus == InstallStatus.DOWNLOADED) {
            completeDownloadedUpdate()
        }
    }

    fun checkForUpdates() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            updateCheckStarted || activity.isFinishing || activity.isDestroyed
        ) return

        updateCheckStarted = true
        updateManager.registerListener(installStateListener)
        updateListenerRegistered = true

        updateManager.getAppUpdateInfo()
            .addOnSuccessListener { info ->
                if (activity.isFinishing || activity.isDestroyed) return@addOnSuccessListener

                when {
                    info.installStatus == InstallStatus.DOWNLOADED -> {
                        completeDownloadedUpdate()
                    }
                    info.updateAvailability == UpdateAvailability.UPDATE_AVAILABLE -> {
                        updateManager.startUpdateFlow(
                            info,
                            AppUpdateOptions.Builder()
                                .appUpdateType(AppUpdateType.FLEXIBLE)
                                .build()
                        ).addOnFailureListener { error ->
                            Log.w(TAG, "RuStore update flow could not be started", error)
                        }
                    }
                }
            }
            .addOnFailureListener { error ->
                Log.i(TAG, "RuStore update check unavailable", error)
            }
    }

    private fun completeDownloadedUpdate() {
        if (updateCompletionStarted || activity.isFinishing || activity.isDestroyed) return
        updateCompletionStarted = true

        updateManager.completeUpdate(
            AppUpdateOptions.Builder()
                .appUpdateType(AppUpdateType.FLEXIBLE)
                .build()
        ).addOnFailureListener { error ->
            updateCompletionStarted = false
            Log.w(TAG, "RuStore update installation could not be completed", error)
        }
    }

    fun destroy() {
        if (updateListenerRegistered) {
            updateManager.unregisterListener(installStateListener)
            updateListenerRegistered = false
        }
    }

    private companion object {
        const val TAG = "CloudNodeRuStore"
    }
}
