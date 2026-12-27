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
import ru.rustore.sdk.review.RuStoreReviewManager
import ru.rustore.sdk.review.RuStoreReviewManagerFactory

/**
 * Isolated integration for RuStore in-app updates and ratings.
 * It does not participate in VPN, CloudNode API, or advertising flows.
 */
class CloudNodeRuStoreSdk(private val activity: Activity) {

    private val updateManager: RuStoreAppUpdateManager by lazy {
        RuStoreAppUpdateManagerFactory.create(activity.applicationContext)
    }
    private val reviewManager: RuStoreReviewManager by lazy {
        RuStoreReviewManagerFactory.create(activity.applicationContext)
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

    /**
     * Ask for a review only after the user has successfully connected five times.
     * RuStore itself decides whether the review form is eligible to be displayed.
     */
    fun onSuccessfulConnection() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            activity.isFinishing || activity.isDestroyed
        ) return

        val prefs = activity.getSharedPreferences(REVIEW_PREFS, Activity.MODE_PRIVATE)
        val successfulConnections = prefs.getInt(KEY_SUCCESSFUL_CONNECTIONS, 0) + 1
        if (successfulConnections < REVIEW_CONNECTION_THRESHOLD) {
            prefs.edit().putInt(KEY_SUCCESSFUL_CONNECTIONS, successfulConnections).apply()
            return
        }

        val now = System.currentTimeMillis()
        val lastAttempt = prefs.getLong(KEY_LAST_REVIEW_ATTEMPT, 0L)
        if (now - lastAttempt < REVIEW_COOLDOWN_MS) {
            prefs.edit().putInt(KEY_SUCCESSFUL_CONNECTIONS, successfulConnections).apply()
            return
        }

        prefs.edit()
            .putInt(KEY_SUCCESSFUL_CONNECTIONS, 0)
            .putLong(KEY_LAST_REVIEW_ATTEMPT, now)
            .apply()

        reviewManager.requestReviewFlow()
            .addOnSuccessListener { reviewInfo ->
                if (!activity.isFinishing && !activity.isDestroyed) {
                    reviewManager.launchReviewFlow(reviewInfo)
                        .addOnFailureListener { error ->
                            Log.i(TAG, "RuStore review flow was not displayed", error)
                        }
                }
            }
            .addOnFailureListener { error ->
                Log.i(TAG, "RuStore review request is not available", error)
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
        const val REVIEW_PREFS = "cloudnode_rustore_review"
        const val KEY_SUCCESSFUL_CONNECTIONS = "successful_connections"
        const val KEY_LAST_REVIEW_ATTEMPT = "last_review_attempt"
        const val REVIEW_CONNECTION_THRESHOLD = 5
        const val REVIEW_COOLDOWN_MS = 90L * 24L * 60L * 60L * 1000L
    }
}
