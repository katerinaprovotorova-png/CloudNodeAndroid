package io.nekohasekai.sagernet.ui

import android.app.Activity
import android.os.Bundle
import com.yandex.mobile.ads.common.YandexAds

/**
 * Temporary entry point for the Yandex Mobile Ads Debug Panel.
 * Does not change the normal CloudNode connection or reward flow.
 */
class CloudNodeAdsDiagnosticsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        YandexAds.enableLogging(true)
        YandexAds.showDebugPanel(this)
    }
}
