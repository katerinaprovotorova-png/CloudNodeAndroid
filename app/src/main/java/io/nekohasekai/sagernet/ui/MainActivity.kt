package io.nekohasekai.sagernet.ui

import android.Manifest.permission.POST_NOTIFICATIONS
import android.annotation.SuppressLint
import android.content.Intent
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.RemoteException
import android.provider.Settings
import android.util.Base64
import android.view.Gravity
import android.view.KeyEvent
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.addCallback
import androidx.annotation.IdRes
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.doOnLayout
import androidx.lifecycle.lifecycleScope
import androidx.preference.PreferenceDataStore
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.navigation.NavigationView
import com.google.android.material.snackbar.Snackbar
import com.my.target.ads.MyTargetView
import com.my.target.ads.RewardedAd as VkRewardedAd
import com.my.target.common.models.IAdLoadingError
import com.my.target.ads.Reward as VkReward
import com.yandex.mobile.ads.banner.BannerAdEventListener
import com.yandex.mobile.ads.banner.BannerAdSize
import com.yandex.mobile.ads.common.AdError
import com.yandex.mobile.ads.common.AdRequest
import com.yandex.mobile.ads.common.AdRequestError
import com.yandex.mobile.ads.common.ImpressionData
import com.yandex.mobile.ads.common.YandexAds
import com.yandex.mobile.ads.rewarded.Reward
import com.yandex.mobile.ads.rewarded.RewardedAd
import com.yandex.mobile.ads.rewarded.RewardedAdEventListener
import com.yandex.mobile.ads.rewarded.RewardedAdLoader
import com.yandex.mobile.ads.rewarded.RewardedAdLoadListener
import io.nekohasekai.sagernet.BuildConfig
import io.nekohasekai.sagernet.GroupType
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.aidl.ISagerNetService
import io.nekohasekai.sagernet.aidl.SpeedDisplayData
import io.nekohasekai.sagernet.aidl.TrafficData
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.bg.SagerConnection
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.GroupManager
import io.nekohasekai.sagernet.database.ProfileManager
import io.nekohasekai.sagernet.database.ProxyGroup
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.database.SubscriptionBean
import io.nekohasekai.sagernet.database.preference.OnPreferenceDataStoreChangeListener
import io.nekohasekai.sagernet.databinding.LayoutMainBinding
import io.nekohasekai.sagernet.fmt.AbstractBean
import io.nekohasekai.sagernet.fmt.KryoConverters
import io.nekohasekai.sagernet.fmt.PluginEntry
import io.nekohasekai.sagernet.group.GroupInterfaceAdapter
import io.nekohasekai.sagernet.group.GroupUpdater
import io.nekohasekai.sagernet.ktx.alert
import io.nekohasekai.sagernet.ktx.isPlay
import io.nekohasekai.sagernet.ktx.isPreview
import io.nekohasekai.sagernet.ktx.launchCustomTab
import io.nekohasekai.sagernet.ktx.parseProxies
import io.nekohasekai.sagernet.ktx.readableMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import moe.matsuri.nb4a.utils.Util
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

class MainActivity : ThemedActivity(),
    SagerConnection.Callback,
    OnPreferenceDataStoreChangeListener,
    NavigationView.OnNavigationItemSelectedListener {

    lateinit var binding: LayoutMainBinding
    lateinit var navigation: NavigationView

    private val premiumSessionPrefs by lazy { getSharedPreferences("cloudnode_session", MODE_PRIVATE) }
    private var rewardedAdLoader: RewardedAdLoader? = null
    private var rewardedAd: RewardedAd? = null
    private var rewardedAdLoading = false
    private var vkRewardedAd: VkRewardedAd? = null
    private var vkRewardedAdLoading = false
    private var vkRewardedAdRequestScheduled = false
    private var rewardedAdShowing = false
    private var pendingRewardedAction: (() -> Unit)? = null
    private var vkRewardGranted = false
    private var vkRewardDismissed = false
    private var vkRewardContinued = false
    private var vkRewardCompletion: (() -> Unit)? = null
    private var cloudNodeSessionStarting = false
    private var rewardedAdLoadError: String? = null
    private var vkBannerAdView: MyTargetView? = null
    private var vkBannerFallbackRequested = false
    private var yandexBannerLoaded = false
    private var bannerFallbackTimeoutJob: Job? = null
    private val vkBannerSlotIds = listOf(2174548, 2177689, 2176428)
    private var cloudNodeRuStoreSdk: CloudNodeRuStoreSdk? = null
    private var ruStoreUpdateCheckStarted = false

    // Access origin is explicit in every API request. The server remains the
    // authority and must validate the origin against the authenticated grant.
    private enum class CloudNodeAccessSource(val apiValue: String) {
        ANDROID_AD("android_ad"),
        TELEGRAM_PREMIUM("telegram_premium"),
        ADMIN_LINK("admin_link")
    }

    // Production Yandex ad units for CloudNode app 20422645.
    private val BANNER_AD_UNIT_ID = BuildConfig.CLOUDNODE_BANNER_AD_UNIT_ID
    private val REWARDED_AD_UNIT_ID = BuildConfig.CLOUDNODE_REWARDED_AD_UNIT_ID
    private val VK_BANNER_SLOT_ID = 2174548
    private val VK_REWARDED_SLOT_ID = 2177692

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = LayoutMainBinding.inflate(layoutInflater)
        binding.fab.initProgress(binding.fabProgress)
        if (themeResId !in intArrayOf(R.style.Theme_SagerNet_Black)) {
            navigation = binding.navView
            binding.drawerLayout.removeView(binding.navViewBlack)
        } else {
            navigation = binding.navViewBlack
            binding.drawerLayout.removeView(binding.navView)
        }
        navigation.setNavigationItemSelectedListener(this)
        // Keep legacy settings out of the CloudNode user interface.
        navigation.menu.findItem(R.id.nav_settings)?.isVisible = false

        showCloudNodeHome()
        onBackPressedDispatcher.addCallback {
            if (binding.fragmentHolder.visibility == View.VISIBLE) {
                showCloudNodeHome()
            } else {
                moveTaskToBack(true)
            }
        }

        // ✅ Логика кнопки самолётика с проверкой платного статуса
        binding.fab.setOnClickListener { handleCloudNodeConnectClick() }
        binding.stats.setOnClickListener { if (DataStore.serviceState.connected) binding.stats.testConnection() }

        setContentView(binding.root)
        handleCloudNodeShortcut(intent)

        // Initialize Yandex Ads first; fall back to VK if the banner path does not respond.
        bannerFallbackTimeoutJob = lifecycleScope.launch {
            delay(8_000)
            if (!isFinishing && !isDestroyed && !yandexBannerLoaded && !vkBannerFallbackRequested) {
                binding.bannerAdView.visibility = View.GONE
                loadVkBannerFallback("тайм-аут Яндекса — 8 секунд")
            }
        }
        android.util.Log.i(
            "CloudNodeAds",
            "Yandex initialization requested: appId=20422645, sdk=8.8.1, bannerUnit=$BANNER_AD_UNIT_ID"
        )
        YandexAds.initialize(this) {
            android.util.Log.i(
                "CloudNodeAds",
                "Yandex initialization callback received; activityFinishing=$isFinishing, activityDestroyed=$isDestroyed"
            )
            if (!vkBannerFallbackRequested) binding.bannerAdView.doOnLayout { _ ->
                val banner = binding.bannerAdView
                if (isFinishing || isDestroyed) {
                    banner.destroy()
                    return@doOnLayout
                }
                var requestedWidthDp = 0
                fun updateAdaptiveBannerSize() {
                    if (isFinishing || isDestroyed) return
                    val adWidthPx = banner.width.takeIf { it > 0 }
                        ?: resources.displayMetrics.widthPixels
                    val adWidthDp = (adWidthPx / resources.displayMetrics.density).toInt()
                    if (adWidthDp <= 0 || adWidthDp == requestedWidthDp) return
                    requestedWidthDp = adWidthDp
                    banner.setAdSize(BannerAdSize.sticky(this, adWidthDp))
                    android.util.Log.i(
                        "CloudNodeAds",
                        "Yandex adaptive banner size recalculated: widthDp=$adWidthDp, widthPx=$adWidthPx"
                    )
                    banner.loadAd(AdRequest.Builder(BANNER_AD_UNIT_ID).build())
                }
                banner.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
                    val newWidth = right - left
                    val oldWidth = oldRight - oldLeft
                    if (newWidth > 0 && newWidth != oldWidth) {
                        banner.post { updateAdaptiveBannerSize() }
                    }
                }
                banner.setBannerAdEventListener(object : BannerAdEventListener {
                    override fun onAdLoaded() {
                        if (vkBannerFallbackRequested) {
                            banner.visibility = View.GONE
                            banner.destroy()
                            return
                        }
                        yandexBannerLoaded = true
                        bannerFallbackTimeoutJob?.cancel()
                        android.util.Log.i(
                            "CloudNodeAds",
                            "Banner loaded: unit=$BANNER_AD_UNIT_ID, view=${banner.width}x${banner.height}px, attached=${banner.isAttachedToWindow}, visibility=${banner.visibility}"
                        )
                        if (isFinishing || isDestroyed) {
                            banner.destroy()
                            return
                        }
                        banner.visibility = View.VISIBLE
                        banner.post {
                            banner.requestLayout()
                            banner.bringToFront()
                            val bannerHeight = banner.height
                            val extraMargin = (8 * resources.displayMetrics.density).toInt()
                            cloudNodeHomeView?.setPadding(
                                cloudNodeHomeView?.paddingLeft ?: 0,
                                cloudNodeHomeView?.paddingTop ?: 0,
                                cloudNodeHomeView?.paddingRight ?: 0,
                                bannerHeight + extraMargin
                            )
                            val lp = binding.stats.layoutParams as CoordinatorLayout.LayoutParams
                            lp.bottomMargin = bannerHeight + extraMargin
                            binding.stats.layoutParams = lp
                        }
                    }
                    override fun onAdFailedToLoad(error: AdRequestError) {
                        android.util.Log.e(
                            "CloudNodeAds",
                            "Banner load failed: unit=$BANNER_AD_UNIT_ID, code=${error.code}, description=${error.description}, view=${banner.width}x${banner.height}px, attached=${banner.isAttachedToWindow}, visibility=${banner.visibility}"
                        )
                        bannerFallbackTimeoutJob?.cancel()
                        banner.visibility = View.GONE
                        lifecycleScope.launch {
                            delay(1_000)
                            loadVkBannerFallback("ошибка Яндекса ${error.code}")
                        }
                    }
                    override fun onAdClicked() {
                        android.util.Log.i("CloudNodeAds", "Banner clicked: unit=$BANNER_AD_UNIT_ID")
                    }
                    override fun onImpression(impressionData: ImpressionData?) {
                        android.util.Log.i(
                            "CloudNodeAds",
                            "Banner impression: unit=$BANNER_AD_UNIT_ID, impressionData=$impressionData"
                        )
                    }
                })
                updateAdaptiveBannerSize()
            }
            loadRewardedAd()
        }

        // Keep the live VPN state while the Activity is recreated (for example,
        // after screen rotation). The service callback will provide the actual state.
        if (DataStore.serviceState != BaseService.State.Connected &&
            DataStore.serviceState != BaseService.State.Connecting
        ) {
            changeState(BaseService.State.Idle)
        }
        connection.connect(this, this)
        DataStore.configurationStore.registerChangeListener(this)
        GroupManager.userInterface = GroupInterfaceAdapter(this)

        if (intent?.action == Intent.ACTION_VIEW) {
            onNewIntent(intent)
        }


        if (Build.VERSION.SDK_INT >= 33) {
            val checkPermission = ContextCompat.checkSelfPermission(this@MainActivity, POST_NOTIFICATIONS)
            if (checkPermission != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this@MainActivity, arrayOf(POST_NOTIFICATIONS), 0)
            }
        }

        if (isPreview) {
            MaterialAlertDialogBuilder(this)
                .setTitle(BuildConfig.PRE_VERSION_NAME)
                .setMessage(R.string.preview_version_hint)
                .setPositiveButton(android.R.string.ok, null)
                .show()
        }
    }

    // Direct VK banner fallback; rewarded inventory is handled separately below.
    // Try all configured formats sequentially in the agreed order.
    private fun loadVkBannerFallback(reason: String) {
        if (vkBannerFallbackRequested || isFinishing || isDestroyed) return
        vkBannerFallbackRequested = true
        bannerFallbackTimeoutJob?.cancel()
        binding.bannerAdView.visibility = View.GONE
        requestVkBannerSlot(0, reason)
    }

    private fun requestVkBannerSlot(index: Int, reason: String) {
        if (isFinishing || isDestroyed) return
        if (index >= vkBannerSlotIds.size) {
            android.util.Log.w("CloudNodeAds", "All VK banner formats returned no ad; reason=$reason")
            return
        }

        val slotId = vkBannerSlotIds[index]
        android.util.Log.i(
            "CloudNodeAds",
            "VK banner fallback request started: slotId=$slotId, attempt=${index + 1}/${vkBannerSlotIds.size}, reason=$reason"
        )
        val vkBanner = MyTargetView(this)
        vkBannerAdView = vkBanner
        vkBanner.setSlotId(slotId)
        vkBanner.setRefreshAd(false)
        vkBanner.setListener(object : MyTargetView.MyTargetViewListener {
            override fun onLoad(myTargetView: MyTargetView) {
                if (isFinishing || isDestroyed) {
                    myTargetView.destroy()
                    return
                }

                val params = CoordinatorLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    gravity = Gravity.BOTTOM
                }
                binding.coordinator.addView(myTargetView, params)
                myTargetView.visibility = View.VISIBLE
                myTargetView.post {
                    myTargetView.requestLayout()
                    myTargetView.bringToFront()
                    val bannerHeight = myTargetView.height
                    val extraMargin = (8 * resources.displayMetrics.density).toInt()
                    cloudNodeHomeView?.setPadding(
                        cloudNodeHomeView?.paddingLeft ?: 0,
                        cloudNodeHomeView?.paddingTop ?: 0,
                        cloudNodeHomeView?.paddingRight ?: 0,
                        bannerHeight + extraMargin
                    )
                    val statsParams = binding.stats.layoutParams as CoordinatorLayout.LayoutParams
                    statsParams.bottomMargin = bannerHeight + extraMargin
                    binding.stats.layoutParams = statsParams
                }
                android.util.Log.i(
                    "CloudNodeAds",
                    "VK banner loaded and attached: slotId=$slotId, size=${myTargetView.width}x${myTargetView.height}px"
                )
            }

            override fun onNoAd(adLoadingError: IAdLoadingError, myTargetView: MyTargetView) {
                android.util.Log.e(
                    "CloudNodeAds",
                    "VK banner has no ad: slotId=$slotId, error=$adLoadingError"
                )
                myTargetView.destroy()
                (myTargetView.parent as? ViewGroup)?.removeView(myTargetView)
                if (vkBannerAdView === myTargetView) vkBannerAdView = null
                lifecycleScope.launch {
                    delay(1_000)
                    requestVkBannerSlot(index + 1, reason)
                }
            }

            override fun onShow(myTargetView: MyTargetView) {
                android.util.Log.i("CloudNodeAds", "VK banner impression/show: slotId=$slotId")
            }

            override fun onClick(myTargetView: MyTargetView) {
                android.util.Log.i("CloudNodeAds", "VK banner clicked: slotId=$slotId")
            }
        })
        vkBanner.load()
    }
    // ================= ПРОВЕРКА PREMIUM ЧЕРЕЗ ИЗОЛИРОВАННЫЙ API =================
    private fun checkPaidStatus(onResult: (Boolean) -> Unit) {
        lifecycleScope.launch(Dispatchers.IO) {
            val api = io.nekohasekai.sagernet.CloudNodeApi(this@MainActivity)
            try {
                val deviceId = Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID)
                    ?: throw IllegalStateException("Не удалось определить устройство")
                // Device registration is silent; free access never requires Telegram linking.
                api.ensureDeviceToken(deviceId)

                val account = api.get("/api/v1/account/status")
                val isPaid = account.optBoolean("premium", false)
                premiumSessionPrefs.edit().putBoolean("premium_access_confirmed", isPaid).apply()
                runOnUiThread { onResult(isPaid) }
            } catch (e: Exception) {
                premiumSessionPrefs.edit().putBoolean("premium_access_confirmed", false).apply()
                runOnUiThread {
                    snackbar("Не удалось проверить Premium: ${e.readableMessage}").show()
                    onResult(false)
                }
            }
        }
    }

        // ================= РЕКЛАМА =================

    private fun loadRewardedAd() {
        if (rewardedAd == null && !rewardedAdLoading) {
            if (rewardedAdLoader == null) rewardedAdLoader = RewardedAdLoader(this)
            rewardedAdLoading = true
            val request = AdRequest.Builder(REWARDED_AD_UNIT_ID).build()
            rewardedAdLoader?.loadAd(request, object : RewardedAdLoadListener {
                override fun onAdLoaded(ad: RewardedAd) {
                    rewardedAd = ad
                    rewardedAdLoading = false
                    rewardedAdLoadError = null
                    android.util.Log.i("CloudNodeAds", "Yandex rewarded ad loaded")
                    showPendingRewardedAd()
                }

                override fun onAdFailedToLoad(adRequestError: AdRequestError) {
                    rewardedAdLoading = false
                    rewardedAdLoadError = "code ${adRequestError.code}: ${adRequestError.description}"
                    android.util.Log.w("CloudNodeAds", "Yandex rewarded ad unavailable: $rewardedAdLoadError")
                    clearPendingRewardedActionIfNoAds()
                }
            })
        }

        // Request direct VK rewarded inventory exactly one second after Yandex.
        if (vkRewardedAd == null && !vkRewardedAdLoading && !vkRewardedAdRequestScheduled) {
            vkRewardedAdRequestScheduled = true
            lifecycleScope.launch {
                delay(1_000)
                vkRewardedAdRequestScheduled = false
                loadVkRewardedAd()
            }
        }
    }

    private fun loadVkRewardedAd() {
        if (vkRewardedAd != null || vkRewardedAdLoading || isFinishing || isDestroyed) return
        vkRewardedAdLoading = true
        val ad = VkRewardedAd(VK_REWARDED_SLOT_ID, this)
        ad.setListener(object : VkRewardedAd.RewardedAdListener {
            override fun onLoad(loadedAd: VkRewardedAd) {
                vkRewardedAdLoading = false
                if (isFinishing || isDestroyed) return
                vkRewardedAd = loadedAd
                android.util.Log.i("CloudNodeAds", "VK rewarded ad loaded: slotId=$VK_REWARDED_SLOT_ID")
                showPendingRewardedAd()
            }

            override fun onNoAd(adLoadingError: IAdLoadingError, failedAd: VkRewardedAd) {
                vkRewardedAdLoading = false
                android.util.Log.w("CloudNodeAds", "VK rewarded ad unavailable: $adLoadingError")
                clearPendingRewardedActionIfNoAds()
            }

            override fun onClick(clickedAd: VkRewardedAd) {
                android.util.Log.i("CloudNodeAds", "VK rewarded ad clicked")
            }

            override fun onFailedToShow(failedAd: VkRewardedAd) {
                vkRewardedAdLoading = false
                vkRewardedAd = null
                rewardedAdShowing = false
                android.util.Log.w("CloudNodeAds", "VK rewarded ad failed to show")
                showRewardedAdAfterFailure()
                loadRewardedAd()
            }

            override fun onDisplay(displayedAd: VkRewardedAd) {
                android.util.Log.i("CloudNodeAds", "VK rewarded ad displayed")
            }

            override fun onDismiss(dismissedAd: VkRewardedAd) {
                vkRewardedAd = null
                rewardedAdShowing = false
                android.util.Log.i("CloudNodeAds", "VK rewarded ad dismissed")
                loadRewardedAd()
            }

            override fun onReward(reward: VkReward, rewarded: VkRewardedAd) {
                vkRewardGranted = true
                android.util.Log.i("CloudNodeConnect", "VK rewarded callback received")
                completeVkRewardIfDismissed()
            }
        })
        ad.load()
    }

    private fun completeVkRewardIfDismissed() {
        if (vkRewardGranted && vkRewardDismissed && !vkRewardContinued) {
            vkRewardContinued = true
            rewardedAdShowing = false
            val completion = vkRewardCompletion
            vkRewardCompletion = null
            runOnUiThread {
                completion?.invoke()
                loadRewardedAd()
            }
        }
    }

    private fun clearPendingRewardedActionIfNoAds() {
        if (!rewardedAdLoading && !vkRewardedAdLoading && !vkRewardedAdRequestScheduled &&
            rewardedAd == null && vkRewardedAd == null
        ) {
            pendingRewardedAction = null
        }
    }

    private fun showPendingRewardedAd() {
        if (rewardedAdShowing) return
        val action = pendingRewardedAction ?: return
        if (rewardedAd != null || vkRewardedAd != null) {
            pendingRewardedAction = null
            showRewardedAd(action)
        }
    }

    private fun showRewardedAd(afterAd: () -> Unit) {
        if (rewardedAdShowing || pendingRewardedAction != null) return

        // Keep Yandex as the primary network; use direct VK only when Yandex has no ready ad.
        rewardedAd?.let {
            showYandexRewardedAd(it, afterAd)
            return
        }
        vkRewardedAd?.let {
            showVkRewardedAd(it, afterAd)
            return
        }

        // Wait silently for whichever network returns an ad first.
        pendingRewardedAction = afterAd
        loadRewardedAd()
    }

    private fun showYandexRewardedAd(ad: RewardedAd, afterAd: () -> Unit) {
        rewardedAdShowing = true
        var rewardGranted = false
        var adDismissed = false
        var continuedAfterAd = false

        fun continueIfAdFullyCompleted() {
            if (rewardGranted && adDismissed && !continuedAfterAd) {
                continuedAfterAd = true
                rewardedAdShowing = false
                runOnUiThread {
                    afterAd()
                    loadRewardedAd()
                }
            }
        }

        ad.setAdEventListener(object : RewardedAdEventListener {
            override fun onAdShown() {}
            override fun onAdClicked() {}
            override fun onAdImpression(impressionData: ImpressionData?) {}

            override fun onRewarded(reward: Reward) {
                rewardGranted = true
                android.util.Log.i("CloudNodeConnect", "Yandex rewarded callback received")
                continueIfAdFullyCompleted()
            }

            override fun onAdFailedToShow(adError: AdError) {
                ad.setAdEventListener(null)
                rewardedAd = null
                rewardedAdShowing = false
                android.util.Log.w("CloudNodeAds", "Yandex rewarded ad failed to show: ${adError.description}")
                showRewardedAd(afterAd)
                loadRewardedAd()
            }

            override fun onAdDismissed() {
                adDismissed = true
                ad.setAdEventListener(null)
                rewardedAd = null
                if (!rewardGranted) {
                    rewardedAdShowing = false
                    snackbar("Чтобы получить доступ, необходимо досмотреть рекламу.").show()
                    loadRewardedAd()
                } else {
                    continueIfAdFullyCompleted()
                }
            }
        })
        ad.show(this)
    }

    private fun showVkRewardedAd(ad: VkRewardedAd, afterAd: () -> Unit) {
        if (rewardedAdShowing) return
        vkRewardedAd = null
        rewardedAdShowing = true
        vkRewardGranted = false
        vkRewardDismissed = false
        vkRewardContinued = false
        vkRewardCompletion = afterAd

        ad.setListener(object : VkRewardedAd.RewardedAdListener {
            override fun onLoad(loadedAd: VkRewardedAd) {}

            override fun onNoAd(adLoadingError: IAdLoadingError, failedAd: VkRewardedAd) {
                android.util.Log.w("CloudNodeAds", "VK rewarded ad no-fill during show: $adLoadingError")
            }

            override fun onClick(clickedAd: VkRewardedAd) {}

            override fun onFailedToShow(failedAd: VkRewardedAd) {
                rewardedAdShowing = false
                vkRewardCompletion = null
                vkRewardGranted = false
                vkRewardDismissed = false
                android.util.Log.w("CloudNodeAds", "VK rewarded ad failed to show")
                showRewardedAd(afterAd)
                loadRewardedAd()
            }

            override fun onDisplay(displayedAd: VkRewardedAd) {}

            override fun onDismiss(dismissedAd: VkRewardedAd) {
                vkRewardDismissed = true
                if (vkRewardGranted) {
                    completeVkRewardIfDismissed()
                } else {
                    // Allow a late reward callback to arrive before treating this as an incomplete view.
                    lifecycleScope.launch {
                        delay(500)
                        if (!vkRewardGranted && !vkRewardContinued) {
                            rewardedAdShowing = false
                            vkRewardCompletion = null
                            snackbar("Чтобы получить доступ, необходимо досмотреть рекламу.").show()
                            loadRewardedAd()
                        }
                    }
                }
            }

            override fun onReward(reward: VkReward, rewarded: VkRewardedAd) {
                vkRewardGranted = true
                android.util.Log.i("CloudNodeConnect", "VK rewarded callback received")
                completeVkRewardIfDismissed()
            }
        })
        ad.show()
    }

    private fun showRewardedAdAfterFailure() {
        val action = pendingRewardedAction ?: return
        pendingRewardedAction = null
        showRewardedAd(action)
    }

    /**
     * Admin-link rewards are protected by a one-time server-issued attempt.
     * Prepare it before showing the ad, then pass the same ID only after the selected
     * network confirms the reward and the ad has been dismissed.
     */
    private fun showAdminLinkRewardedAd() {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val api = io.nekohasekai.sagernet.CloudNodeApi(this@MainActivity)
                val deviceId = Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID)
                    ?: throw IllegalStateException("Не удалось определить устройство")
                api.ensureDeviceToken(deviceId)
                val prepared = api.post("/api/v1/admin-link/reward/prepare")
                val attemptId = prepared.optString("attempt_id").trim()
                if (attemptId.isBlank()) {
                    throw IllegalStateException("Сервер не подготовил рекламную попытку")
                }
                runOnUiThread {
                    showRewardedAd {
                        startCloudNodeSession(
                            isPremium = false,
                            adminLink = true,
                            adminLinkAttemptId = attemptId,
                            grantReward = true
                        )
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("CloudNodeConnect", "Admin-link reward preparation failed", e)
                runOnUiThread {
                    snackbar("Не удалось подготовить рекламный доступ: ${e.message ?: "ошибка API"}").show()
                }
            }
        }
    }

    // ================= СОЗДАНИЕ СЕАНСА ЧЕРЕЗ CLOUDNODE API =================

    private fun handleCloudNodeShortcut(shortcutIntent: Intent?) {
        if (shortcutIntent == null) return
        val action = shortcutIntent.getStringExtra("cloudnode_shortcut_action")
            ?: if (shortcutIntent.getBooleanExtra("cloudnode_tile_connect", false)) "toggle" else return

        shortcutIntent.removeExtra("cloudnode_shortcut_action")
        shortcutIntent.removeExtra("cloudnode_tile_connect")

        binding.root.post {
            when (action) {
                "enable" -> {
                    if (!DataStore.serviceState.canStop) handleCloudNodeConnectClick()
                }
                "disable" -> {
                    if (DataStore.serviceState.canStop) handleCloudNodeConnectClick()
                }
                "toggle" -> handleCloudNodeConnectClick()
            }
        }
    }

    private fun handleCloudNodeConnectClick() {
        if (DataStore.serviceState.canStop) {
            // Notify the isolated API immediately; the local tunnel must stop
            // even if the API is temporarily unreachable.
            stopCloudNodeSession()
            SagerNet.stopService()
            return
        }
        if (premiumSessionPrefs.getBoolean("external_profile_active", false)) {
            showRewardedAd { startExternalProfileSession() }
            return
        }
        if (premiumSessionPrefs.getBoolean("admin_link_active", false)) {
            showAdminLinkRewardedAd()
            return
        }
        // Paid Premium keeps its subscription flow. Every non-Premium VPN
        // connection must obtain a fresh rewarded-ad callback first; remaining
        // server-side access never bypasses a new ad.
        checkPaidStatus { isPaid ->
            if (isPaid) {
                fetchAndConnectPremium()
            } else {
                val adminLink = premiumSessionPrefs.getBoolean("admin_link_active", false)
                showRewardedAd {
                    if (adminLink) {
                        showAdminLinkRewardedAd()
                    } else {
                        fetchAndConnectTrialAfterReward()
                    }
                }
            }
        }
    }

    // This method is called only from the successful rewarded-ad continuation.
    private fun fetchAndConnectTrialAfterReward() {
        startCloudNodeSession(
            isPremium = false,
            adminLink = false,
            grantReward = true
        )
    }

    private fun fetchAndConnectPremium() {
        startCloudNodeSession(
            isPremium = true,
            adminLink = false,
            grantReward = false
        )
    }

    // Premium is purchased in Telegram. The ad grants temporary Android ad
    // access only; it must not be reported to the API as a paid Premium user.
    private fun connectToTelegramAfterAd() {
        startCloudNodeSession(
            isPremium = false,
            adminLink = false,
            grantReward = true,
            openTelegramAfterConnect = true
        )
    }

    /**
     * A single clipboard entry point. CloudNode links are validated by the
     * CloudNode API; all other supported VPN links stay local on this device.
     */
    private fun importLinkFromClipboard() {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager
        val link = clipboard?.primaryClip?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
        if (link.isBlank()) {
            snackbar("Буфер обмена пуст. Скопируйте ссылку и повторите.").show()
            return
        }

        val supported = link.startsWith("vless://", true) ||
            link.startsWith("vmess://", true) ||
            link.startsWith("trojan://", true) ||
            link.startsWith("https://", true) ||
            link.startsWith("cloudnode://", true)
        if (!supported) {
            snackbar("Формат ссылки не поддерживается.").show()
            return
        }

        // The domain is not proof of ownership: administrator links may use
        // a different host. Ask CloudNode API to match the exact user in our
        // configured Marzban instance before treating the link as external.
        importAdminLinkFromClipboard(link)
    }

    /**
     * A third-party profile is stored locally. Its one-hour timer starts only
     * when VPN becomes connected; after expiry the next connection requires an ad.
     */
    private fun importExternalProfileFromClipboard(link: String) {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val beans = parseProxies(link)
                if (beans.isEmpty()) throw IllegalStateException("Ссылка не содержит поддерживаемый профиль")
                val groupId = DataStore.selectedGroup.takeIf { it > 0 } ?: 1L
                val profile = ProfileManager.createProfile(groupId, beans.first())
                premiumSessionPrefs.edit()
                    .putBoolean("external_profile_active", true)
                    .putLong("external_profile_id", profile.id)
                    .putLong("external_profile_group_id", groupId)
                    .putBoolean("external_profile_access_confirmed", false)
                    .putBoolean("external_profile_session_pending", false)
                    .putBoolean("external_profile_session_expired", false)
                    .putLong("external_profile_session_expires_at", 0L)
                    .apply()
                runOnUiThread {
                    DataStore.selectedGroup = groupId
                    DataStore.selectedProxy = profile.id
                    DataStore.currentProfile = profile.id
                    refreshAdminLinkUi()
                    snackbar("Ссылка добавлена. Для каждого подключения потребуется реклама.").show()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    snackbar("Не удалось добавить ссылку: ${e.readableMessage}").show()
                }
            }
        }
    }

    private fun startExternalProfileSession() {
        if (cloudNodeSessionStarting) return
        cloudNodeSessionStarting = true
        cloudNodeHomeConnectButton?.isEnabled = false
        cloudNodeHomeConnectButton?.alpha = 0.7f
        val profileId = premiumSessionPrefs.getLong("external_profile_id", 0L)
        val groupId = premiumSessionPrefs.getLong("external_profile_group_id", 0L)
        lifecycleScope.launch(Dispatchers.IO) {
            val profileExists = profileId > 0L && groupId > 0L &&
                ProfileManager.getProfile(profileId) != null
            runOnUiThread {
                if (!profileExists) {
                    cloudNodeSessionStarting = false
                    cloudNodeHomeConnectButton?.isEnabled = true
                    cloudNodeHomeConnectButton?.alpha = 1f
                    premiumSessionPrefs.edit()
                        .putBoolean("external_profile_active", false)
                        .putBoolean("external_profile_session_pending", false)
                        .apply()
                    refreshAdminLinkUi()
                    snackbar("Сторонний профиль не найден. Добавьте ссылку заново.").show()
                    return@runOnUiThread
                }
                DataStore.selectedGroup = groupId
                DataStore.selectedProxy = profileId
                DataStore.currentProfile = profileId
                premiumSessionPrefs.edit()
                    .putBoolean("external_profile_access_confirmed", false)
                    .putBoolean("external_profile_session_pending", true)
                    .putBoolean("external_profile_session_expired", false)
                    .putLong("external_profile_session_expires_at", 0L)
                    .apply()
                connect.launch(null)
            }
        }
    }

    private fun showExternalProfileSessionLimitDialog() {
        if (isFinishing || isDestroyed) return
        MaterialAlertDialogBuilder(this)
            .setTitle("Время подключения завершено")
            .setMessage("Стороннее подключение ограничено одним часом или 5 ГБ трафика. Ссылка сохранена на устройстве. Для нового подключения снова потребуется реклама.")
            .setPositiveButton("Посмотреть рекламу") { _, _ ->
                showRewardedAd { startExternalProfileSession() }
            }
            .setNegativeButton("Позже", null)
            .show()
    }

    private fun startCloudNodeSession(
        isPremium: Boolean,
        adminLink: Boolean = false,
        adminLinkAttemptId: String? = null,
        grantReward: Boolean,
        openTelegramAfterConnect: Boolean = false
    ) {
        if (!isPremium && !grantReward) {
            android.util.Log.e("CloudNodeConnect", "Blocked free session without a confirmed rewarded-ad grant")
            snackbar("Для бесплатного подключения необходимо полностью посмотреть рекламу.").show()
            return
        }
        if (cloudNodeSessionStarting) {
            snackbar("Запрос на подключение уже выполняется. Подождите.").show()
            return
        }
        cloudNodeSessionStarting = true
        premiumSessionPrefs.edit()
            .putBoolean("open_telegram_after_vpn_connect", false)
            .apply()
        runOnUiThread {
            snackbar("Подготовка подключения...").show()
            binding.fab.isEnabled = false
            cloudNodeHomeConnectButton?.isEnabled = false
            cloudNodeHomeConnectButton?.alpha = 0.7f
        }

        lifecycleScope.launch(Dispatchers.IO) {
            val api = io.nekohasekai.sagernet.CloudNodeApi(this@MainActivity)
            var stage = "Подготовка запроса"
            var apiSessionStarted = false
            try {
                stage = "Регистрация устройства в CloudNode API"
                android.util.Log.i("CloudNodeConnect", "STEP 2: $stage")
                val deviceId = Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID)
                    ?: throw IllegalStateException("Не удалось определить устройство")
                // Free ad access registers this installation only.
                // Telegram linking is reserved for the separately paid Premium flow.
                api.ensureDeviceToken(deviceId)

                val accessSource = when {
                    isPremium -> CloudNodeAccessSource.TELEGRAM_PREMIUM
                    adminLink -> CloudNodeAccessSource.ADMIN_LINK
                    else -> CloudNodeAccessSource.ANDROID_AD
                }

                // A reward grant is created only after the ad SDK calls onRewarded.
                // The source is sent explicitly; the API must validate it server-side.
                if (!isPremium && grantReward) {
                    // A newly completed rewarded ad starts a fresh package.
                    premiumSessionPrefs.edit().putLong("cloudnode_access_expires_at", 0L).apply()
                    stage = if (adminLink) "Продление доступа администратора после рекламы"
                        else "Выдача стандартного доступа после рекламы"
                    android.util.Log.i("CloudNodeConnect", "STEP 3: $stage")
                    val grant = if (adminLink) {
                        val attemptId = adminLinkAttemptId?.trim().orEmpty()
                        if (attemptId.isBlank()) {
                            throw IllegalStateException("Не получен идентификатор рекламной попытки. Повторите подключение.")
                        }
                        api.post(
                            "/api/v1/admin-link/reward",
                            JSONObject().put("attempt_id", attemptId)
                        )
                    } else {
                        api.post(
                            "/api/v1/access/reward",
                            JSONObject().put("access_source", accessSource.apiValue)
                        )
                    }

                    if (!grant.optBoolean("granted", false)) {
                        throw IllegalStateException("Сервер не подтвердил выдачу рекламного доступа")
                    }
                    val grantedSeconds = grant.optLong("duration_seconds", -1L)
                    val grantedTraffic = grant.optLong("traffic_limit_bytes", -1L)
                    val expectedSeconds = if (adminLink) 60L * 60L else 30L * 60L
                    val expectedTraffic = if (adminLink) 5L * 1024L * 1024L * 1024L
                        else 250L * 1024L * 1024L
                    if (grantedSeconds != expectedSeconds || grantedTraffic != expectedTraffic) {
                        throw IllegalStateException(
                            "Сервер вернул неверные параметры рекламного доступа " +
                                "(время=$grantedSeconds сек., трафик=$grantedTraffic байт; " +
                                "ожидалось $expectedSeconds сек. и $expectedTraffic байт)"
                        )
                    }
                }

                stage = "Создание VPN-сеанса на сервере"
                android.util.Log.i("CloudNodeConnect", "STEP 4: $stage")
                val session = api.post(
                    "/api/v1/session/start",
                    JSONObject().put("access_source", accessSource.apiValue)
                )
                if (!session.optBoolean("active", false)) {
                    throw IllegalStateException("Сервер не подтвердил запуск VPN-сеанса")
                }
                // Persist cleanup responsibility immediately after the server confirms
                // session creation, before profile download/parsing can fail.
                apiSessionStarted = true
                premiumSessionPrefs.edit()
                    .putBoolean("api_session_active", true)
                    .putBoolean("api_session_premium", isPremium)
                    .putBoolean("api_session_admin_link", adminLink)
                    // This session is being provisioned; do not mistake the
                    // not-yet-started Android tunnel for a user disconnect.
                    .putBoolean("api_session_connect_requested", false)
                    .putBoolean("api_session_local_connected", false)
                    .putBoolean("api_session_cleanup_pending", false)
                    .apply()

                // The server owns Marzban provisioning and returns a short-lived profile.
                stage = "Получение VPN-профиля"
                android.util.Log.i("CloudNodeConnect", "STEP 5: $stage")
                val profileResponse = api.get(
                    if (adminLink) "/api/v1/admin-link/profile" else "/api/v1/vpn/profile"
                )
                val profileLink = profileResponse.optString("profile_link")
                if (profileLink.isBlank()) {
                    throw IllegalStateException("Сервер не вернул VPN-профиль")
                }
                if (!isPremium) {
                    val expectedProfileLimit = if (adminLink) 5L * 1024L * 1024L * 1024L
                        else 250L * 1024L * 1024L
                    val profileLimit = profileResponse.optLong("traffic_limit_bytes", -1L)
                    val profileUsed = profileResponse.optLong("traffic_used_bytes", -1L)
                    if (profileLimit != expectedProfileLimit || profileUsed < 0L || profileUsed >= profileLimit) {
                        val expectedLabel = if (adminLink) "5 ГБ" else "250 МБ"
                        throw IllegalStateException(
                            "Профиль Marzban не подтвердил лимит $expectedLabel " +
                                "(лимит=$profileLimit, использовано=$profileUsed байт)"
                        )
                    }
                }

                stage = "Проверка и импорт VPN-профиля"
                android.util.Log.i("CloudNodeConnect", "STEP 6: $stage")
                val beans = parseProxies(profileLink)
                if (beans.isEmpty()) {
                    throw IllegalStateException("Не удалось разобрать VPN-профиль")
                }

                val targetGroupId = DataStore.selectedGroup.takeIf { it > 0 } ?: 1L
                // Keep unrelated profiles and groups intact.
                val savedAdminProfileId = if (adminLink) premiumSessionPrefs.getLong("admin_profile_id", 0L) else 0L
                val entity: ProxyEntity = if (savedAdminProfileId > 0L) {
                    ProfileManager.getProfile(savedAdminProfileId)
                        ?: ProfileManager.createProfile(targetGroupId, beans.first()).also {
                            premiumSessionPrefs.edit()
                                .putLong("admin_profile_id", it.id)
                                .putLong("admin_profile_group_id", targetGroupId)
                                .apply()
                        }
                } else {
                    ProfileManager.createProfile(targetGroupId, beans.first()).also {
                        if (adminLink) premiumSessionPrefs.edit()
                            .putLong("admin_profile_id", it.id)
                            .putLong("admin_profile_group_id", targetGroupId)
                            .apply()
                    }
                }

                DataStore.selectedGroup = entity.groupId
                DataStore.selectedProxy = entity.id
                DataStore.currentProfile = entity.id
                premiumSessionPrefs.edit()
                    .putBoolean("api_session_active", true)
                    .putBoolean("api_session_premium", isPremium)
                    .putBoolean("api_session_admin_link", adminLink)
                    .putBoolean("premium_access_confirmed", isPremium)
                    .putBoolean("cloudnode_access_tracking", true)
                    .putBoolean("open_telegram_after_vpn_connect", openTelegramAfterConnect)
                    .apply()

                android.util.Log.i("CloudNodeConnect", "STEP 7: Profile imported; requesting Android VPN connection")
                runOnUiThread {
                    // Mark the local tunnel launch before requesting Android VPN
                    // permission. The stats poll must not delete the Marzban user
                    // during the short interval before the tunnel reaches Connected.
                    premiumSessionPrefs.edit()
                        .putBoolean("api_session_connect_requested", true)
                        .apply()
                    connect.launch(null)
                }
            } catch (e: Exception) {
                android.util.Log.e("CloudNodeConnect", "FAILED at stage: $stage", e)
                // Do not leave an API-side session running when profile retrieval or import fails.
                // If stop cannot be confirmed, preserve the marker so status polling retries it.
                var stopConfirmed = false
                try {
                    api.post("/api/v1/session/abort")
                    stopConfirmed = true
                } catch (stopError: Exception) {
                    android.util.Log.w("CloudNodeConnect", "Could not stop failed API session; cleanup will be retried", stopError)
                }
                premiumSessionPrefs.edit()
                    .putBoolean("api_session_active", apiSessionStarted && !stopConfirmed)
                    .putBoolean("api_session_premium", apiSessionStarted && !stopConfirmed && isPremium)
                    .putBoolean("api_session_admin_link", apiSessionStarted && !stopConfirmed && adminLink)
                    .putBoolean("api_session_connect_requested", false)
                    .putBoolean("api_session_local_connected", false)
                    .putBoolean("api_session_cleanup_pending", apiSessionStarted && !stopConfirmed)
                    .putBoolean("premium_access_confirmed", false)
                    .apply()
                runOnUiThread {
                    cloudNodeSessionStarting = false
                    binding.fab.isEnabled = true
                    cloudNodeHomeConnectButton?.isEnabled = true
                    cloudNodeHomeConnectButton?.alpha = 1f
                    MaterialAlertDialogBuilder(this@MainActivity)
                        .setTitle("Не удалось подключиться к сети")
                        .setMessage("На каком этапе возникла ошибка:\n$stage\n\nПричина:\n${e.readableMessage}\n\nСделайте скриншот этого сообщения и пришлите его — по нему можно будет точно определить, что исправлять.")
                        .setPositiveButton("Понятно", null)
                        .show()
                }
            }
        }
    }

    private fun stopCloudNodeSession() {
        if (!premiumSessionPrefs.getBoolean("api_session_active", false)) return
        // Keep the marker until the server confirms the stop. The status poll
        // retries this idempotent request if the device briefly loses network.
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                // Ordinary disconnect stops only the active session.
                // The CloudNode Marzban user is retained until explicit link refusal.
                io.nekohasekai.sagernet.CloudNodeApi(this@MainActivity)
                    .post("/api/v1/session/stop")
                premiumSessionPrefs.edit()
                    .putBoolean("api_session_active", false)
                    .putBoolean("api_session_premium", false)
                    .putBoolean("api_session_admin_link", false)
                    .putBoolean("api_session_connect_requested", false)
                    .putBoolean("api_session_local_connected", false)
                    .putBoolean("api_session_cleanup_pending", false)
                    .apply()
            } catch (e: Exception) {
                android.util.Log.w("CloudNodeSession", "Не удалось подтвердить остановку сессии; повторим запрос", e)
            }
        }
    }

        // ================= PREMIUM: ЛИМИТ ОДНОЙ VPN-СЕССИИ =================

    private fun showPremiumSessionLimitDialog() {
        if (isFinishing || isDestroyed) return
        MaterialAlertDialogBuilder(this)
            .setTitle("Время подключения завершено")
            .setMessage("Один непрерывный сеанс Premium ограничен 60 минутами. Подписка и оставшийся трафик сохранены — можно подключиться снова.")
            .setPositiveButton("Подключить снова") { _, _ ->
                checkPaidStatus { isPaid ->
                    runOnUiThread {
                        if (isPaid && !DataStore.serviceState.canStop) {
                            // A new Premium connection must obtain a fresh server-side session
                            // and profile; never reconnect using the expired local profile.
                            fetchAndConnectPremium()
                        } else if (!isPaid) {
                            snackbar("Не удалось подтвердить Premium. Проверьте подписку и подключение к интернету.").show()
                        }
                    }
                }
            }
            .setNegativeButton("Позже", null)
            .setCancelable(true)
            .show()
    }

    // ✅ ОБРАБОТКА АВТОМАТИЧЕСКОГО ИМПОРТА ПОСЛЕ ОПЛАТЫ
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleCloudNodeShortcut(intent)
        val uri = intent.data ?: return
        
        // Обработка автоматического импорта после оплаты через бота
        if (uri.scheme == "https" && uri.host == "t.me" && uri.path?.startsWith("/CloudNodeBot") == true) {
            val startParam = uri.getQueryParameter("start") ?: return
            if (startParam.startsWith("import_")) {
                val encodedLink = startParam.removePrefix("import_")
                try {
                    val linkBytes = Base64.decode(encodedLink, Base64.DEFAULT)
                    val link = String(linkBytes)
                    lifecycleScope.launch(Dispatchers.IO) {
                        importProfile(Uri.parse(link))
                    }
                } catch (e: Exception) {
                    runOnUiThread { snackbar("Ошибка импорта: ${e.readableMessage}").show() }
                }
                return
            }
        }
        
        // Стандартная обработка подписок и профилей
        lifecycleScope.launch(Dispatchers.IO) {
            if (uri.scheme == "sn" && uri.host == "subscription" || uri.scheme == "clash") {
                importSubscription(uri)
            } else {
                importProfile(uri)
            }
        }
    }

    fun urlTest(): Int {
        if (!DataStore.serviceState.connected || connection.service == null) {
            error("not started")
        }
        return connection.service!!.urlTest()
    }

    suspend fun importSubscription(uri: Uri) {
        val group: ProxyGroup
        val url = uri.getQueryParameter("url")
        if (!url.isNullOrBlank()) {
            group = ProxyGroup(type = GroupType.SUBSCRIPTION)
            val subscription = SubscriptionBean()
            group.subscription = subscription
            subscription.link = url
            group.name = uri.getQueryParameter("name")
        } else {
            val data = uri.encodedQuery.takeIf { !it.isNullOrBlank() } ?: return
            try {
                group = KryoConverters.deserialize(
                    ProxyGroup().apply { export = true }, Util.zlibDecompress(Util.b64Decode(data))
                ).apply { export = false }
            } catch (e: Exception) {
                runOnUiThread { alert(e.readableMessage).show() }
                return
            }
        }
        val name = group.name.takeIf { !it.isNullOrBlank() } ?: group.subscription?.link ?: group.subscription?.token
        if (name.isNullOrBlank()) return
        group.name = group.name.takeIf { !it.isNullOrBlank() } ?: ("Subscription #" + System.currentTimeMillis())

        runOnUiThread {
            displayFragment(ConfigurationFragment())
            MaterialAlertDialogBuilder(this@MainActivity).setTitle(R.string.subscription_import)
                .setMessage(getString(R.string.subscription_import_message, name))
                .setPositiveButton(R.string.yes) { _, _ -> lifecycleScope.launch(Dispatchers.IO) { finishImportSubscription(group) } }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    private suspend fun finishImportSubscription(subscription: ProxyGroup) {
        GroupManager.createGroup(subscription)
        GroupUpdater.startUpdate(subscription, true)
    }

    suspend fun importProfile(uri: Uri) {
        val profile = try {
            parseProxies(uri.toString()).getOrNull(0) ?: error(getString(R.string.no_proxies_found))
        } catch (e: Exception) {
            runOnUiThread { alert(e.readableMessage).show() }
            return
        }
        runOnUiThread {
            MaterialAlertDialogBuilder(this@MainActivity).setTitle(R.string.profile_import)
                .setMessage(getString(R.string.profile_import_message, profile.displayName()))
                .setPositiveButton(R.string.yes) { _, _ -> lifecycleScope.launch(Dispatchers.IO) { finishImportProfile(profile) } }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    private suspend fun finishImportProfile(profile: AbstractBean) {
        val targetId = DataStore.selectedGroupForImport()
        ProfileManager.createProfile(targetId, profile)
        runOnUiThread {
            displayFragment(ConfigurationFragment())
            snackbar(resources.getQuantityString(R.plurals.added, 1, 1)).show()
        }
    }

    override fun missingPlugin(profileName: String, pluginName: String) {
        val pluginEntity = PluginEntry.find(pluginName)
        if (pluginEntity == null) {
            snackbar(getString(R.string.plugin_unknown, pluginName)).show()
            return
        }
        MaterialAlertDialogBuilder(this).setTitle(R.string.missing_plugin)
            .setMessage(getString(R.string.profile_requiring_plugin, profileName, pluginEntity.displayName))
            .setPositiveButton(R.string.action_download) { _, _ -> showDownloadDialog(pluginEntity) }
            .setNeutralButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.action_learn_more) { _, _ -> launchCustomTab("https://matsuridayo.github.io/nb4a-plugin/") }
            .show()
    }

    private fun showDownloadDialog(pluginEntry: PluginEntry) {
        var index = 0; var playIndex = -1; var fdroidIndex = -1
        val items = mutableListOf<String>()
        if (pluginEntry.downloadSource.playStore) { items.add(getString(R.string.install_from_play_store)); playIndex = index++ }
        if (pluginEntry.downloadSource.fdroid) { items.add(getString(R.string.install_from_fdroid)); fdroidIndex = index++ }
        items.add(getString(R.string.download)); val downloadIndex = index

        MaterialAlertDialogBuilder(this).setTitle(pluginEntry.name)
            .setItems(items.toTypedArray()) { _, which ->
                when (which) {
                    playIndex -> launchCustomTab("https://play.google.com/store/apps/details?id=${pluginEntry.packageName}")
                    fdroidIndex -> launchCustomTab("https://f-droid.org/packages/${pluginEntry.packageName}/")
                    downloadIndex -> launchCustomTab(pluginEntry.downloadSource.downloadLink)
                }
            }.show()
    }

    override fun onNavigationItemSelected(item: MenuItem): Boolean {
        if (item.isChecked) binding.drawerLayout.closeDrawers() else {
            return displayFragmentWithId(item.itemId)
        }
        return true
    }

    @SuppressLint("CommitTransaction")
    fun displayFragment(fragment: ToolbarFragment) {
        binding.fragmentHolder.visibility = View.VISIBLE
        cloudNodeHomeView?.visibility = View.GONE
        binding.stats.allowShow = true
        binding.stats.visibility = View.VISIBLE
        binding.fab.show()
        binding.fabProgress.visibility = View.VISIBLE
        supportFragmentManager.beginTransaction().replace(R.id.fragment_holder, fragment).commitAllowingStateLoss()
        binding.drawerLayout.closeDrawers()
    }

    private var cloudNodeHomeView: View? = null
    private var cloudNodeHomeStatus: TextView? = null
    private var cloudNodeHomeStats: TextView? = null
    private var cloudNodeStatsJob: Job? = null
    private var cloudNodeCountdownJob: Job? = null
    private var cloudNodeTrafficSummary = "Данные сервера загружаются…"
    private var adminLinkActions: LinearLayout? = null
    private var cloudNodeHomeConnectButton: LinearLayout? = null

    private fun showCloudNodeHome() {
        binding.fragmentHolder.visibility = View.GONE
        if (cloudNodeHomeView == null) {
            val density = resources.displayMetrics.density
            fun dp(value: Int) = (value * density).toInt()
            val navy = android.graphics.Color.rgb(10, 17, 32)
            val panel = android.graphics.Color.rgb(20, 31, 52)
            val white = android.graphics.Color.WHITE
            val muted = android.graphics.Color.rgb(177, 190, 210)
            val accent = android.graphics.Color.rgb(83, 156, 255)

            fun rounded(color: Int, radius: Int = 20): android.graphics.drawable.GradientDrawable =
                android.graphics.drawable.GradientDrawable().apply {
                    setColor(color)
                    cornerRadius = dp(radius).toFloat()
                }
            fun label(value: String, size: Float, color: Int, bold: Boolean = false) =
                TextView(this).apply {
                    text = value
                    textSize = size
                    setTextColor(color)
                    if (bold) typeface = android.graphics.Typeface.DEFAULT_BOLD
                }
            fun actionButton(value: String, onClick: () -> Unit, primary: Boolean = false) =
                Button(this).apply {
                    text = value
                    isAllCaps = false
                    textSize = 15f
                    setTextColor(if (primary) white else android.graphics.Color.rgb(220, 232, 248))
                    background = rounded(if (primary) accent else android.graphics.Color.rgb(37, 53, 77), 14)
                    setOnClickListener { onClick() }
                    stateListAnimator = null
                }

            val page = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(28), dp(20), dp(32))
                setBackgroundColor(navy)
            }
            page.addView(label("CloudNode", 30f, white, true))
            page.addView(label("Интернет без лишних сложностей", 15f, muted).apply {
                setPadding(0, dp(4), 0, dp(22))
            })

            val statusCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18), dp(18), dp(18), dp(18))
                background = rounded(panel)
            }
            statusCard.addView(label("СОСТОЯНИЕ ПОДКЛЮЧЕНИЯ", 11f, muted, true))
            cloudNodeHomeStatus = label("○  Сеть не доступна", 19f, white, true).apply {
                setPadding(0, dp(10), 0, 0)
            }
            statusCard.addView(cloudNodeHomeStatus)
            cloudNodeHomeStats = label("", 13f, muted).apply {
                setPadding(0, dp(10), 0, 0)
                maxLines = 3
                visibility = View.GONE
            }
            statusCard.addView(cloudNodeHomeStats)
            page.addView(statusCard, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(18) })

            val connectButton = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER
                setPadding(dp(12), dp(7), dp(12), dp(7))
                background = rounded(accent, 14)
                isClickable = true
                isFocusable = true
                setOnClickListener { handleCloudNodeConnectClick() }
                addView(label("Включить", 16f, white, true).apply {
                    gravity = android.view.Gravity.CENTER
                })
                addView(label("Посмотрите короткую рекламу для бесплатного подключения", 10f, white).apply {
                    gravity = android.view.Gravity.CENTER
                    alpha = 0.9f
                })
            }
            cloudNodeHomeConnectButton = connectButton
            page.addView(connectButton, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(64)
            ).apply { bottomMargin = dp(10) })

            val adminActions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            adminActions.addView(actionButton("Добавить ссылку из буфера обмена", {
                if (premiumSessionPrefs.getBoolean("admin_link_active", false) ||
                    premiumSessionPrefs.getBoolean("external_profile_active", false)) revokeDirectLink()
                else importLinkFromClipboard()
            }))
            adminLinkActions = adminActions
            page.addView(adminActions, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) })
            refreshAdminLinkUi()

            val premiumCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18), dp(12), dp(18), dp(12))
                background = rounded(panel)
            }
            premiumCard.addView(actionButton("Подключить Premium", {
                // Rewarded ad creates a temporary 30-minute / 250-MiB ad grant,
                // then Telegram opens only after the VPN tunnel is connected.
                showRewardedAd { connectToTelegramAfterAd() }
            }))
            page.addView(premiumCard, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) })

            val donateButton = actionButton("Поддержать проект", {
                launchCustomTab("https://yoomoney.ru/to/4100119515794399")
            })
            page.addView(donateButton, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(50)
            ))
            val scroll = ScrollView(this).apply {
                isFillViewport = true
                clipToPadding = false
                addView(page, ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ))
            }
            cloudNodeHomeView = scroll
            binding.coordinator.addView(scroll, 0, CoordinatorLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }
        cloudNodeHomeView?.visibility = View.VISIBLE
        refreshAdminLinkUi()
        cloudNodeHomeView?.bringToFront()
        // The CloudNode home screen replaces the legacy NekoBox controls.
        binding.fab.hide()
        binding.fabProgress.visibility = View.GONE
        binding.stats.visibility = View.GONE
        binding.bannerAdView.bringToFront()
    }

    fun displayFragmentWithId(@IdRes id: Int): Boolean {
        when (id) {
            R.id.nav_connect -> {
                binding.drawerLayout.closeDrawers()
                binding.fab.performClick()
                return true
            }
            R.id.nav_watch_ad -> {
                binding.drawerLayout.closeDrawers()
                when {
                    premiumSessionPrefs.getBoolean("external_profile_active", false) ->
                        showRewardedAd { startExternalProfileSession() }
                    premiumSessionPrefs.getBoolean("admin_link_active", false) ->
                        showAdminLinkRewardedAd()
                    else -> showRewardedAd { fetchAndConnectTrialAfterReward() }
                }
                return true
            }
            R.id.nav_buy_premium -> {
                binding.drawerLayout.closeDrawers()
                // Temporary ad access first; paid Premium is purchased in Telegram.
                showRewardedAd { connectToTelegramAfterAd() }
                return true
            }
            R.id.nav_donate -> {
                binding.drawerLayout.closeDrawers()
                launchCustomTab("https://yoomoney.ru/to/4100119515794399")
                return true
            }
            R.id.nav_stats -> {
                binding.drawerLayout.closeDrawers()
                showCloudNodeStats()
                return true
            }
            R.id.nav_settings -> displayFragment(SettingsFragment())
            else -> return false
        }
        navigation.menu.findItem(id).isChecked = true
        return true
    }


    private fun refreshAdminLinkUi() {
        val linked = premiumSessionPrefs.getBoolean("admin_link_active", false) ||
            premiumSessionPrefs.getBoolean("external_profile_active", false)
        adminLinkActions?.visibility = View.VISIBLE
        (adminLinkActions?.getChildAt(0) as? Button)?.text =
            if (linked) "Отказаться от использования прямой ссылки"
            else "Добавить ссылку из буфера обмена"
    }

    private fun importAdminLinkFromClipboard(link: String) {
        val supported = link.startsWith("vless://", true) || link.startsWith("vmess://", true) ||
            link.startsWith("trojan://", true) || link.startsWith("https://", true)
        if (!supported) {
            snackbar("Ссылка CloudNode имеет неподдерживаемый формат.").show()
            return
        }
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val api = io.nekohasekai.sagernet.CloudNodeApi(this@MainActivity)
                val deviceId = Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID)
                    ?: throw IllegalStateException("Не удалось определить устройство")
                // Device registration is silent; Telegram is reserved for Premium.
                api.ensureDeviceToken(deviceId)
                val result = api.post(
                    "/api/v1/admin-link/import",
                    JSONObject()
                        .put("link", link)
                        .put("access_source", CloudNodeAccessSource.ADMIN_LINK.apiValue)
                )
                val canonicalLink = result.optString("profile_link")
                if (canonicalLink.isBlank()) throw IllegalStateException("Сервер не вернул проверенный VPN-профиль")
                val beans = parseProxies(canonicalLink)
                if (beans.isEmpty()) throw IllegalStateException("Ссылка не содержит поддерживаемый профиль")
                val groupId = DataStore.selectedGroup.takeIf { it > 0 } ?: 1L
                val profile = ProfileManager.createProfile(groupId, beans.first())
                premiumSessionPrefs.edit()
                    .putBoolean("admin_link_active", true)
                    .putBoolean("external_profile_active", false)
                    .putBoolean("external_profile_access_confirmed", false)
                    .putString("admin_link_username", result.optString("username"))
                    .putLong("admin_profile_id", profile.id)
                    .putLong("admin_profile_group_id", groupId)
                    .putBoolean("api_session_active", false)
                    .apply()
                DataStore.selectedGroup = groupId
                DataStore.selectedProxy = profile.id
                DataStore.currentProfile = profile.id
                runOnUiThread {
                    refreshAdminLinkUi()
                    snackbar("Ссылка CloudNode подтверждена. Для подключения посмотрите рекламу: 1 час и 5 ГБ.").show()
                }
            } catch (e: Exception) {
                // A definitive 404 means the CloudNode profile was not found.
                // Never fall back to importing a CloudNode link as an external profile.
                val isNotFound = e.message?.contains("HTTP 404") == true
                runOnUiThread {
                    if (isNotFound) {
                        snackbar("Эта ссылка больше недействительна или профиль удалён. Обратитесь к администратору, чтобы получить новую действующую ссылку.").show()
                    } else {
                        snackbar("Не удалось проверить ссылку на нашем сервере: ${e.readableMessage}").show()
                    }
                }
            }
        }
    }

    private fun revokeDirectLink() {
        val cloudNodeLink = premiumSessionPrefs.getBoolean("admin_link_active", false)
        val externalLink = premiumSessionPrefs.getBoolean("external_profile_active", false)
        if (!cloudNodeLink && !externalLink) return
        if (DataStore.serviceState.canStop) SagerNet.stopService()

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                if (cloudNodeLink) {
                    io.nekohasekai.sagernet.CloudNodeApi(this@MainActivity)
                        .delete("/api/v1/admin-link")
                }
                val profileId = premiumSessionPrefs.getLong(
                    if (cloudNodeLink) "admin_profile_id" else "external_profile_id", 0L
                )
                val groupId = premiumSessionPrefs.getLong(
                    if (cloudNodeLink) "admin_profile_group_id" else "external_profile_group_id", 0L
                )
                if (profileId > 0L && groupId > 0L) ProfileManager.deleteProfile(groupId, profileId)
                premiumSessionPrefs.edit()
                    .putBoolean("admin_link_active", false)
                    .putBoolean("external_profile_active", false)
                    .putBoolean("external_profile_access_confirmed", false)
                    .putBoolean("external_profile_session_expired", false)
                    .putBoolean("external_profile_session_pending", false)
                    .putLong("external_profile_session_expires_at", 0L)
                    .putBoolean("api_session_active", false)
                    .putBoolean("api_session_admin_link", false)
                    .putBoolean("api_session_connect_requested", false)
                    .putBoolean("api_session_local_connected", false)
                    .putBoolean("api_session_cleanup_pending", false)
                    .remove("admin_link_username")
                    .remove("admin_profile_id")
                    .remove("admin_profile_group_id")
                    .remove("external_profile_id")
                    .remove("external_profile_group_id")
                    .remove("premium_session_expires_at")
                    .apply()
                runOnUiThread {
                    refreshAdminLinkUi()
                    cloudNodeHomeStats?.text = "Остаток времени: —\nИспользовано: —\nОсталось трафика: —"
                    snackbar(
                        if (cloudNodeLink) "Прямая ссылка CloudNode удалена, пользователь удалён с нашего сервера."
                        else "Сторонняя ссылка удалена из приложения. На чужом сервере ничего не изменено."
                    ).show()
                }
            } catch (e: Exception) {
                runOnUiThread { snackbar("Не удалось отказаться от использования ссылки: " + e.readableMessage).show() }
            }
        }
    }

    private fun openCloudNodeTelegram() {
        val telegramUri = Uri.parse("tg://resolve?domain=CloudNodeBot&start=from_app_android")
        try {
            startActivity(Intent(Intent.ACTION_VIEW, telegramUri))
        } catch (_: Exception) {
            launchCustomTab("https://t.me/CloudNodeBot?start=from_app_android")
        }
    }

    /**
     * Marzban's 250 MiB quota is 262,144,000 bytes.
     * Android Formatter may render that byte count as 262 MB; use the same
     * binary megabyte unit as Marzban so the app displays 250 MB.
     */
    private fun formatCloudNodeTraffic(bytes: Long): String {
        val megabytes = bytes.toDouble() / (1024.0 * 1024.0)
        return if (megabytes == megabytes.toLong().toDouble()) {
            "${megabytes.toLong()} МБ"
        } else {
            String.format(java.util.Locale.getDefault(), "%.2f МБ", megabytes)
        }
    }

    private fun shouldShowCloudNodeAccessStats(): Boolean =
        premiumSessionPrefs.getBoolean("api_session_active", false) ||
            premiumSessionPrefs.getBoolean("external_profile_active", false)

    private fun startLocalAccessCountdown() {
        if (cloudNodeCountdownJob != null) return
        cloudNodeCountdownJob = lifecycleScope.launch {
            while (true) {
                // A third-party profile has no CloudNode account-status endpoint,
                // so its locally enforced one-hour limit remains local.
                if (premiumSessionPrefs.getBoolean("external_profile_active", false)) {
                    val expiresAt = premiumSessionPrefs.getLong("external_profile_session_expires_at", 0L)
                    val seconds = ((expiresAt - System.currentTimeMillis() + 999L) / 1000L)
                        .coerceAtLeast(0L)
                    val timeText = if (expiresAt > 0L) "${(seconds + 59L) / 60L} мин"
                        else "ожидание подключения"
                    cloudNodeHomeStats?.text =
                        "Сторонний профиль\nОстаток времени: $timeText\nТрафик учитывается по тарифу стороннего сервера"
                    cloudNodeHomeStats?.visibility = if (
                        DataStore.serviceState == BaseService.State.Connected
                    ) View.VISIBLE else View.GONE
                }
                // CloudNode access is deliberately NOT counted down from the phone clock.
                // Its remaining time and traffic are refreshed from the authoritative API.
                delay(1_000)
            }
        }
    }

    private fun startCloudNodeStatsPolling() {
        if (cloudNodeStatsJob != null) return
        cloudNodeStatsJob = lifecycleScope.launch(Dispatchers.IO) {
            val api = io.nekohasekai.sagernet.CloudNodeApi(this@MainActivity)
            while (true) {
                val apiSessionTracked = premiumSessionPrefs.getBoolean("api_session_active", false)
                val adminLinked = premiumSessionPrefs.getBoolean("admin_link_active", false)
                val premiumTracked = premiumSessionPrefs.getBoolean("api_session_premium", false)
                val externalProfileActive = premiumSessionPrefs.getBoolean("external_profile_active", false)
                val localTunnelWasConnected = premiumSessionPrefs.getBoolean("api_session_local_connected", false)
                val cleanupPending = premiumSessionPrefs.getBoolean("api_session_cleanup_pending", false)
                // Retry cleanup only after a real local connection/disconnect, or
                // when an earlier failed provisioning cleanup is explicitly pending.
                // Never delete a freshly-created Marzban user while Android is still
                // importing the profile or waiting for the VPN permission dialog.
                if (apiSessionTracked &&
                    (cleanupPending ||
                        (localTunnelWasConnected && DataStore.serviceState == BaseService.State.Stopped))
                ) {
                    try {
                        api.post(
                            if (cleanupPending) "/api/v1/session/abort"
                            else "/api/v1/session/stop"
                        )
                        premiumSessionPrefs.edit()
                            .putBoolean("api_session_active", false)
                            .putBoolean("api_session_premium", false)
                            .putBoolean("api_session_admin_link", false)
                            .putBoolean("api_session_connect_requested", false)
                            .putBoolean("api_session_local_connected", false)
                            .putBoolean("api_session_cleanup_pending", false)
                            .apply()
                    } catch (e: Exception) {
                        android.util.Log.w("CloudNodeSession", "Повторная очистка CloudNode-сеанса не удалась", e)
                    }
                }
                if (externalProfileActive) {
                    val expiresAt = premiumSessionPrefs.getLong("external_profile_session_expires_at", 0L)
                    val remainingSeconds = ((expiresAt - System.currentTimeMillis() + 999L) / 1000L)
                        .coerceAtLeast(0L)
                    val timeText = if (expiresAt > 0L) {
                        "${remainingSeconds / 60} мин"
                    } else {
                        "ожидание нового подключения"
                    }
                    runOnUiThread {
                        cloudNodeHomeStats?.text =
                            "Сторонний VPN-профиль\nОстаток времени: $timeText\nТрафик учитывается по тарифу стороннего сервера"
                        cloudNodeHomeStats?.visibility = if (
                            DataStore.serviceState == BaseService.State.Connected
                        ) View.VISIBLE else View.GONE
                    }
                } else if (api.hasDeviceToken()) {
                    try {
                        val access = when {
                            adminLinked -> api.get("/api/v1/admin-link/status")
                            premiumTracked -> api.get("/api/v1/account/status")
                            else -> api.get("/api/v1/access/status")
                        }
                        val session = api.get("/api/v1/session/status")

                        val accessAvailable = if (premiumTracked) {
                            access.optBoolean("premium", false)
                        } else {
                            access.optBoolean("available", false)
                        }
                        val sessionActive = session.optBoolean("active", false)
                        val remainingSeconds = if (sessionActive) {
                            session.optLong("remaining_seconds", access.optLong("remaining_seconds", 0L))
                        } else {
                            access.optLong("remaining_seconds", 0L)
                        }.coerceAtLeast(0L)
                        val limit = access.optLong("traffic_limit_bytes", 0L).coerceAtLeast(0L)
                        val used = access.optLong("traffic_used_bytes", 0L).coerceAtLeast(0L)
                        val remaining = (limit - used).coerceAtLeast(0L)

                        val timeText = if (remainingSeconds > 0L) {
                            val minutes = (remainingSeconds + 59L) / 60L
                            if (minutes >= 60L) "${minutes / 60L} ч ${minutes % 60L} мин" else "${minutes} мин"
                        } else "Сеанс завершён"

                        val trafficText = if (limit > 0L) {
                            "Использовано: ${formatCloudNodeTraffic(used)} из ${formatCloudNodeTraffic(limit)}" +
                                "\nОсталось трафика: ${formatCloudNodeTraffic(remaining)}"
                        } else "Трафик: данные сервера недоступны"
                        val standardRewardedAccess = !premiumTracked && !adminLinked && !externalProfileActive
                        val cloudNodeAccess = !externalProfileActive

                        // The server session is authoritative. Restore the local marker
                        // if Android lost it while the rewarded session is still active.
                        if (standardRewardedAccess && sessionActive && !apiSessionTracked) {
                            premiumSessionPrefs.edit()
                                .putBoolean("api_session_active", true)
                                .putBoolean("api_session_premium", false)
                                .putBoolean("api_session_admin_link", false)
                                .apply()
                        }

                        runOnUiThread {
                            if (cloudNodeAccess && accessAvailable && remainingSeconds > 0L) {
                                cloudNodeTrafficSummary = trafficText
                                cloudNodeHomeStats?.text = "Остаток времени: $timeText\n$trafficText"
                                cloudNodeHomeStats?.visibility = if (
                                    DataStore.serviceState == BaseService.State.Connected
                                ) View.VISIBLE else View.GONE
                            } else if (DataStore.serviceState == BaseService.State.Connected) {
                                cloudNodeHomeStats?.text =
                                    "Остаток времени: данные сервера недоступны\nТрафик: данные сервера недоступны"
                                cloudNodeHomeStats?.visibility = View.VISIBLE
                            } else {
                                cloudNodeHomeStats?.visibility = View.GONE
                            }
                            // The backend is authoritative. If the grant or its session
                            // expired while the app was in background, stop the local
                            // Android tunnel immediately after the next status refresh.
                            val grantExpired = !accessAvailable || remainingSeconds <= 0L ||
                                (limit > 0L && remaining <= 0L)
                            // The server may expire access while the app is in the background.
                            // Stop only a tunnel that is actually connected; an idle app
                            // must retain the ability to show current remaining access.
                            if (grantExpired && apiSessionTracked &&
                                DataStore.serviceState == BaseService.State.Connected) {
                                if (!premiumTracked) {
                                    premiumSessionPrefs.edit()
                                        .putBoolean("free_access_expired_prompt_pending", true)
                                        .apply()
                                }
                                // The API status check has detected expiry or traffic exhaustion.
                                // End the server session before stopping the local tunnel.
                                stopCloudNodeSession()
                                SagerNet.stopService()
                            }
                        }
                    } catch (e: Exception) {
                        android.util.Log.w("CloudNodeStats", "Не удалось обновить статус доступа", e)
                        runOnUiThread {
                            // Keep the immediate placeholder or last successful server values
                            // visible during a temporary API/network failure.
                            if (DataStore.serviceState == BaseService.State.Connected) {
                                if (cloudNodeHomeStats?.text.isNullOrBlank()) {
                                    cloudNodeHomeStats?.text =
                                        "Остаток времени: загружаем данные сервера…\nТрафик: загружаем данные сервера…"
                                }
                                cloudNodeHomeStats?.visibility = View.VISIBLE
                            }
                        }
                    }
                }
                delay(1_000)
            }
        }
    }

    private fun showFreeAccessExpiredDialogIfNeeded() {
        if (isFinishing || isDestroyed ||
            !premiumSessionPrefs.getBoolean("free_access_expired_prompt_pending", false)) return

        premiumSessionPrefs.edit()
            .putBoolean("free_access_expired_prompt_pending", false)
            .apply()

        val isAdminLink = premiumSessionPrefs.getBoolean("admin_link_active", false)
        val dialog = android.app.Dialog(this, android.R.style.Theme_Material_NoActionBar)
        val density = resources.displayMetrics.density
        fun dp(value: Int): Int = (value * density).toInt()
        fun roundedBackground(
            colors: IntArray,
            radiusDp: Int,
            strokeColor: Int? = null,
            strokeWidthDp: Int = 1
        ) = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            colors
        ).apply {
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeColor != null) setStroke(dp(strokeWidthDp), strokeColor)
        }

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(20), dp(24), dp(18))
            background = roundedBackground(
                intArrayOf(android.graphics.Color.rgb(4, 18, 43), android.graphics.Color.rgb(3, 13, 32)),
                0
            )
        }

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            addView(page, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }

        val brand = TextView(this).apply {
            text = "☁ CloudNode"
            textSize = 29f
            gravity = Gravity.CENTER
            setTextColor(android.graphics.Color.WHITE)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            letterSpacing = 0.01f
        }
        page.addView(brand, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(58)
        ))

        val topSpace = View(this)
        page.addView(topSpace, LinearLayout.LayoutParams(1, 0, 0.7f))

        val symbol = TextView(this).apply {
            text = "◷"
            textSize = 92f
            gravity = Gravity.CENTER
            setTextColor(android.graphics.Color.rgb(31, 174, 255))
            setTypeface(typeface, android.graphics.Typeface.NORMAL)
        }
        page.addView(symbol, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(142)
        ))

        val title = TextView(this).apply {
            text = if (isAdminLink) "Доступ завершён" else "Бесплатная сессия\nзавершена"
            textSize = 30f
            gravity = Gravity.CENTER
            setTextColor(android.graphics.Color.WHITE)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(14), 0, dp(8))
        }
        page.addView(title, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        val subtitle = TextView(this).apply {
            text = if (isAdminLink)
                "Час доступа или 5 ГБ закончились. Ссылка CloudNode сохранена."
            else
                "30 минут или 250 МБ бесплатного доступа закончились."
            textSize = 19f
            gravity = Gravity.CENTER
            setTextColor(android.graphics.Color.rgb(198, 211, 232))
            setPadding(dp(8), dp(8), dp(8), dp(24))
        }
        page.addView(subtitle)

        val offer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
            background = roundedBackground(
                intArrayOf(android.graphics.Color.rgb(17, 43, 86), android.graphics.Color.rgb(14, 36, 73)),
                24,
                android.graphics.Color.rgb(27, 62, 115)
            )
        }
        val playIcon = TextView(this).apply {
            text = "▶"
            textSize = 29f
            gravity = Gravity.CENTER
            setTextColor(android.graphics.Color.WHITE)
            background = roundedBackground(
                intArrayOf(android.graphics.Color.rgb(14, 133, 239), android.graphics.Color.rgb(0, 103, 213)),
                16
            )
        }
        offer.addView(playIcon, LinearLayout.LayoutParams(dp(66), dp(66)))
        val offerText = TextView(this).apply {
            text = if (isAdminLink) "Посмотрите короткую рекламу\nи продлите доступ" else "Посмотрите короткую рекламу\nи продолжите бесплатно"
            textSize = 17f
            setTextColor(android.graphics.Color.WHITE)
            setPadding(dp(16), 0, 0, 0)
        }
        offer.addView(offerText, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
        ))
        page.addView(offer, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })

        val continueButton = TextView(this).apply {
            text = "▶   Включить"
            textSize = 23f
            gravity = Gravity.CENTER
            setTextColor(android.graphics.Color.WHITE)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            background = roundedBackground(
                intArrayOf(android.graphics.Color.rgb(24, 166, 255), android.graphics.Color.rgb(0, 111, 244)),
                40
            )
            isClickable = true
            isFocusable = true
            setOnClickListener {
                dialog.dismiss()
                if (isAdminLink) {
                    showAdminLinkRewardedAd()
                } else {
                    showRewardedAd { fetchAndConnectTrialAfterReward() }
                }
            }
        }
        page.addView(continueButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(78)
        ).apply { topMargin = dp(24) })

        val note = TextView(this).apply {
            text = "После просмотра рекламы подключение возобновится"
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(android.graphics.Color.rgb(151, 169, 198))
            setPadding(dp(8), dp(22), dp(8), dp(8))
        }
        page.addView(note)

        val later = TextView(this).apply {
            text = "Позже"
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(android.graphics.Color.rgb(151, 169, 198))
            setPadding(dp(20), dp(14), dp(20), dp(8))
            isClickable = true
            isFocusable = true
            setOnClickListener { dialog.dismiss() }
        }
        page.addView(later, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        val bottomSpace = View(this)
        page.addView(bottomSpace, LinearLayout.LayoutParams(1, 0, 0.5f))

        dialog.setContentView(scroll)
        dialog.setCancelable(false)
        dialog.setCanceledOnTouchOutside(false)
        dialog.show()
        dialog.window?.apply {
            setLayout(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundDrawableResource(android.R.color.transparent)
            statusBarColor = android.graphics.Color.rgb(4, 18, 43)
            navigationBarColor = android.graphics.Color.rgb(0, 0, 0)
            addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        }
    }

    private fun showCloudNodeStats() {
        val message = getString(R.string.cloudnode_connection_status) + ": " + binding.status.text +
            "\n\n" + getString(R.string.cloudnode_upload) + ": " + binding.tx.text +
            "\n" + getString(R.string.cloudnode_download) + ": " + binding.rx.text
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.cloudnode_statistics)
            .setMessage(message)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun changeState(state: BaseService.State, msg: String? = null, animate: Boolean = false) {
        val previousState = DataStore.serviceState
        DataStore.serviceState = state
        if (state == BaseService.State.Connected &&
            previousState != BaseService.State.Connected &&
            premiumSessionPrefs.getBoolean("api_session_active", false)
        ) {
            if (cloudNodeRuStoreSdk == null) cloudNodeRuStoreSdk = CloudNodeRuStoreSdk(this)
            cloudNodeRuStoreSdk?.onSuccessfulConnection()
        }
        binding.fab.changeState(state, DataStore.serviceState, animate)
        binding.stats.changeState(state)
        cloudNodeHomeStatus?.text = if (state == BaseService.State.Connected) {
            "●  В сети"
        } else if (state == BaseService.State.Connecting) {
            "◌  Ищем сеть..."
        } else {
            "○  Сеть не доступна"
        }
        cloudNodeHomeStatus?.setTextColor(
            if (state == BaseService.State.Connected) android.graphics.Color.rgb(76, 175, 80)
            else android.graphics.Color.WHITE
        )
        if (state != BaseService.State.Connected) {
            cloudNodeHomeStats?.visibility = View.GONE
        } else {
            // Show the stats row together with "В сети"; the API poll replaces
            // this placeholder with authoritative server values as soon as they arrive.
            if (cloudNodeHomeStats?.text.isNullOrBlank()) {
                cloudNodeHomeStats?.text =
                    "Остаток времени: загружаем данные сервера…\nТрафик: загружаем данные сервера…"
            }
            cloudNodeHomeStats?.visibility = View.VISIBLE
        }
        val connectTitle = cloudNodeHomeConnectButton?.getChildAt(0) as? TextView
        val connectSubtitle = cloudNodeHomeConnectButton?.getChildAt(1) as? TextView
        when (state) {
            BaseService.State.Connected -> {
                connectTitle?.text = "Отключиться"
                connectSubtitle?.text = "Сеть работает — нажмите, чтобы отключить"
                cloudNodeHomeConnectButton?.isEnabled = true
                cloudNodeHomeConnectButton?.alpha = 1f
            }
            BaseService.State.Connecting -> {
                connectTitle?.text = "Подключение..."
                connectSubtitle?.text = "Подождите, устанавливаем соединение"
                cloudNodeHomeConnectButton?.isEnabled = false
                cloudNodeHomeConnectButton?.alpha = 0.75f
            }
            BaseService.State.Stopping -> {
                connectTitle?.text = "Отключение..."
                connectSubtitle?.text = "Отключаемся..."
                cloudNodeHomeConnectButton?.isEnabled = false
                cloudNodeHomeConnectButton?.alpha = 0.75f
            }
            else -> {
                connectTitle?.text = "Включить"
                connectSubtitle?.text = "Посмотрите короткую рекламу для бесплатного подключения"
                cloudNodeHomeConnectButton?.isEnabled = true
                cloudNodeHomeConnectButton?.alpha = 1f
            }
        }

        if (state == BaseService.State.Connected) {
            premiumSessionPrefs.edit()
                .putBoolean("api_session_connect_requested", false)
                .putBoolean("api_session_local_connected", true)
                .putBoolean("api_session_cleanup_pending", false)
                .apply()

        }

        if (state == BaseService.State.Stopped &&
            premiumSessionPrefs.getBoolean("api_session_active", false) &&
            (premiumSessionPrefs.getBoolean("api_session_connect_requested", false) ||
                premiumSessionPrefs.getBoolean("api_session_local_connected", false))) {
            // If Android failed to establish the tunnel, or the user disconnected,
            // release the temporary server-side user now (with retry if offline).
            stopCloudNodeSession()
        }

        if (state == BaseService.State.Connected &&
            premiumSessionPrefs.getBoolean("open_telegram_after_vpn_connect", false)) {
            premiumSessionPrefs.edit().putBoolean("open_telegram_after_vpn_connect", false).apply()
            openCloudNodeTelegram()
        }

        if (state == BaseService.State.Stopped &&
            premiumSessionPrefs.getBoolean("open_telegram_after_vpn_connect", false)) {
            premiumSessionPrefs.edit().putBoolean("open_telegram_after_vpn_connect", false).apply()
            snackbar("Не удалось подключиться к сети. Telegram не открыт. Повторите попытку.").show()
        }

        if (state == BaseService.State.Stopped &&
            premiumSessionPrefs.getBoolean("premium_session_expired", false)) {
            premiumSessionPrefs.edit().remove("premium_session_expired").apply()
            showPremiumSessionLimitDialog()
        }
        if (state == BaseService.State.Stopped &&
            premiumSessionPrefs.getBoolean("external_profile_session_expired", false)) {
            // No extra dialog: the next Connect press requires a new rewarded ad.
            premiumSessionPrefs.edit()
                .putBoolean("external_profile_session_expired", false)
                .putBoolean("external_profile_session_pending", false)
                .putLong("external_profile_session_expires_at", 0L)
                .apply()
        }
        if (state == BaseService.State.Stopped) {
            showFreeAccessExpiredDialogIfNeeded()
        }

        if (msg != null) snackbar(getString(R.string.vpn_error, msg)).show()
    }

    override fun snackbarInternal(text: CharSequence): Snackbar {
        return Snackbar.make(binding.coordinator, text, Snackbar.LENGTH_LONG).apply {
            if (binding.fab.isShown) anchorView = binding.fab
        }
    }

    override fun stateChanged(state: BaseService.State, profileName: String?, msg: String?) {
        changeState(state, msg, true)
    }

    val connection = SagerConnection(SagerConnection.CONNECTION_ID_MAIN_ACTIVITY_FOREGROUND, true)
    override fun onServiceConnected(service: ISagerNetService) = changeState(
        try { BaseService.State.values()[service.state] } catch (_: RemoteException) { BaseService.State.Idle }
    )

    override fun onServiceDisconnected() = changeState(BaseService.State.Idle)
    override fun onBinderDied() {
        connection.disconnect(this)
        connection.connect(this, this)
    }

    private val connect = registerForActivityResult(VpnRequestActivity.StartService()) {
        cloudNodeSessionStarting = false
        binding.fab.isEnabled = true
        cloudNodeHomeConnectButton?.isEnabled = true
        cloudNodeHomeConnectButton?.alpha = 1f
        if (it) {
            // A non-OK activity result is not sufficient to conclude that VPN
            // authorization is absent on every Android/OEM implementation.
            if (android.net.VpnService.prepare(this) == null) {
                android.util.Log.w(
                    "CloudNodeVpnPermission",
                    "Non-OK activity result, but VpnService.prepare() confirms authorization; starting VPN service"
                )
                SagerNet.startService()
            } else {
                android.util.Log.e(
                    "CloudNodeVpnPermission",
                    "VPN authorization is still required after non-OK activity result"
                )
                // Android VPN permission was not granted; no external one-hour timer may start.
                if (premiumSessionPrefs.getBoolean("external_profile_active", false)) {
                    premiumSessionPrefs.edit()
                        .putBoolean("external_profile_session_pending", false)
                        .putLong("external_profile_session_expires_at", 0L)
                        .apply()
                }
                // Release a CloudNode server session if this was a CloudNode connection.
                stopCloudNodeSession()
                snackbar(R.string.vpn_permission_denied).show()
            }
        }
    }

    override fun cbSpeedUpdate(stats: SpeedDisplayData) {
        binding.stats.updateSpeed(stats.txRateProxy, stats.rxRateProxy)
    }

    override fun cbTrafficUpdate(data: TrafficData) {
        lifecycleScope.launch(Dispatchers.IO) { ProfileManager.postUpdate(data) }
    }

    override fun cbSelectorUpdate(id: Long) {
        val old = DataStore.selectedProxy
        DataStore.selectedProxy = id
        DataStore.currentProfile = id
        lifecycleScope.launch(Dispatchers.IO) {
            ProfileManager.postUpdate(old, true)
            ProfileManager.postUpdate(id, true)
        }
    }

    override fun onPreferenceDataStoreChanged(store: PreferenceDataStore, key: String) {
        when (key) {
            Key.SERVICE_MODE -> onBinderDied()
            Key.PROXY_APPS, Key.BYPASS_MODE, Key.INDIVIDUAL -> {
                if (DataStore.serviceState.canStop) {
                    snackbar(getString(R.string.need_reload)).setAction(R.string.apply) { SagerNet.reloadService() }.show()
                }
            }
        }
    }

    override fun onStart() {
        connection.updateConnectionId(SagerConnection.CONNECTION_ID_MAIN_ACTIVITY_FOREGROUND)
        super.onStart()
        startCloudNodeStatsPolling()
        startLocalAccessCountdown()
        window.decorView.post { showFreeAccessExpiredDialogIfNeeded() }
    }

    override fun onStop() {
        cloudNodeStatsJob?.cancel()
        cloudNodeStatsJob = null
        cloudNodeCountdownJob?.cancel()
        cloudNodeCountdownJob = null
        connection.updateConnectionId(SagerConnection.CONNECTION_ID_MAIN_ACTIVITY_BACKGROUND)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (!ruStoreUpdateCheckStarted &&
            DataStore.serviceState != BaseService.State.Connected &&
            DataStore.serviceState != BaseService.State.Connecting
        ) {
            ruStoreUpdateCheckStarted = true
            if (cloudNodeRuStoreSdk == null) cloudNodeRuStoreSdk = CloudNodeRuStoreSdk(this)
            cloudNodeRuStoreSdk?.checkForUpdates()
        }
    }

    override fun onDestroy() {
        bannerFallbackTimeoutJob?.cancel()
        super.onDestroy()
        cloudNodeRuStoreSdk?.destroy()
        GroupManager.userInterface = null
        DataStore.configurationStore.unregisterChangeListener(this)
        connection.disconnect(this)
        rewardedAd?.setAdEventListener(null)
        rewardedAd = null
        rewardedAdLoader = null
        vkRewardedAd?.setListener(null)
        vkRewardedAd = null
        pendingRewardedAction = null
        binding.bannerAdView.destroy()
        vkBannerAdView?.let { banner ->
            banner.destroy()
            (banner.parent as? ViewGroup)?.removeView(banner)
        }
        vkBannerAdView = null
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (super.onKeyDown(keyCode, event)) return true
                binding.drawerLayout.open()
                navigation.requestFocus()
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (binding.drawerLayout.isOpen) {
                    binding.drawerLayout.close()
                    return true
                }
            }
        }
        if (super.onKeyDown(keyCode, event)) return true
        if (binding.drawerLayout.isOpen) return false
        val fragment = supportFragmentManager.findFragmentById(R.id.fragment_holder) as? ToolbarFragment
        return fragment != null && fragment.onKeyDown(keyCode, event)
    }
}