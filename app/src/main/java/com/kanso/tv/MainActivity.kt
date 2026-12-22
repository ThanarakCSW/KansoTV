package com.kanso.tv

import android.app.Activity
import android.content.ComponentCallbacks2
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/**
 * Ultra-lightweight TV Home Launcher activity.
 * Zero periodic timers, zero background services, vector-only home cards,
 * and on-demand app drawer that frees memory as soon as it is hidden.
 */
class MainActivity : Activity() {

    private lateinit var appLauncher: AppLauncher
    private lateinit var pinnedStore: PinnedAppsStore
    private lateinit var networkMonitor: NetworkMonitor
    private lateinit var drawerController: AppsDrawerController

    private lateinit var homeContainer: View
    private lateinit var tvDate: TextView
    private lateinit var netDot: View
    private lateinit var netIcon: ImageView
    private lateinit var netText: TextView

    private lateinit var cardTv: View
    private lateinit var cardYoutube: View
    private lateinit var cardSettings: View
    private lateinit var cardBrowser: View
    private lateinit var cardAllApps: View
    private lateinit var secondaryRow: LinearLayout
    private lateinit var toastBanner: TextView

    private val dynamicPinnedViews = ArrayList<View>(PinnedAppsStore.MAX_PINNED)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val hideToastRunnable = Runnable { toastBanner.visibility = View.GONE }

    private var lastFocusedHomeViewId: Int = R.id.card_tv

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        appLauncher = AppLauncher(this)
        pinnedStore = PinnedAppsStore(this)

        bindViews()
        setupCoreCards()
        setupNetworkMonitor()
        setupDrawer()
        rebuildPinnedCards()

        cardTv.requestFocus()
    }

    override fun onStart() {
        super.onStart()
        updateDateOnce()
        networkMonitor.start()
    }

    override fun onResume() {
        super.onResume()
        if (!drawerController.isOpened()) {
            val target = findViewById<View>(lastFocusedHomeViewId) ?: cardTv
            target.requestFocus()
        }
    }

    override fun onStop() {
        super.onStop()
        networkMonitor.stop()
        if (!drawerController.isOpened()) {
            drawerController.releaseMemory()
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            drawerController.releaseMemory()
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        drawerController.shutdown()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (drawerController.isOpened()) {
            drawerController.close()
        }
        // Standard Launcher behavior: Back on the Home screen does not exit the Home Activity.
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && drawerController.isOpened()) {
            drawerController.close()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun bindViews() {
        homeContainer = findViewById(R.id.home_container)
        tvDate = findViewById(R.id.tv_date)
        netDot = findViewById(R.id.net_dot)
        netIcon = findViewById(R.id.net_icon)
        netText = findViewById(R.id.net_text)

        cardTv = findViewById(R.id.card_tv)
        cardYoutube = findViewById(R.id.card_youtube)
        cardSettings = findViewById(R.id.card_settings)
        cardBrowser = findViewById(R.id.card_browser)
        cardAllApps = findViewById(R.id.card_all_apps)
        secondaryRow = findViewById(R.id.secondary_row)
        toastBanner = findViewById(R.id.toast_banner)
    }

    private fun setupCoreCards() {
        attachFocusScale(cardTv)
        attachFocusScale(cardYoutube)
        attachFocusScale(cardSettings)
        attachFocusScale(cardBrowser)
        attachFocusScale(cardAllApps)

        cardTv.setOnClickListener {
            lastFocusedHomeViewId = R.id.card_tv
            if (!appLauncher.launchTv()) showToast(getString(R.string.launch_error))
        }
        cardYoutube.setOnClickListener {
            lastFocusedHomeViewId = R.id.card_youtube
            if (!appLauncher.launchYouTube()) showToast(getString(R.string.launch_error))
        }
        cardSettings.setOnClickListener {
            lastFocusedHomeViewId = R.id.card_settings
            if (!appLauncher.launchSettings()) showToast(getString(R.string.launch_error))
        }
        cardBrowser.setOnClickListener {
            lastFocusedHomeViewId = R.id.card_browser
            if (!appLauncher.launchBrowser()) showToast(getString(R.string.launch_error))
        }
        cardAllApps.setOnClickListener {
            lastFocusedHomeViewId = R.id.card_all_apps
            homeContainer.visibility = View.GONE
            drawerController.open()
        }
    }

    private fun setupNetworkMonitor() {
        networkMonitor = NetworkMonitor(this) { status ->
            if (!status.isConnected) {
                netDot.setBackgroundResource(R.drawable.bg_dot_offline)
                netIcon.setImageResource(R.drawable.ic_offline)
                netText.text = getString(R.string.net_offline)
                return@NetworkMonitor
            }
            netDot.setBackgroundResource(R.drawable.bg_dot_online)
            when (status.transport) {
                NetworkMonitor.Transport.WIFI -> {
                    netIcon.setImageResource(R.drawable.ic_wifi)
                    val ssid = status.wifiSsid
                    netText.text = if (ssid != null) {
                        "${getString(R.string.net_wifi)} • $ssid"
                    } else {
                        "${getString(R.string.net_wifi)} • ${getString(R.string.net_online)}"
                    }
                }
                NetworkMonitor.Transport.ETHERNET -> {
                    netIcon.setImageResource(R.drawable.ic_ethernet)
                    netText.text = getString(R.string.net_ethernet)
                }
                else -> {
                    netIcon.setImageResource(R.drawable.ic_wifi)
                    netText.text = getString(R.string.net_online)
                }
            }
        }
    }

    private fun setupDrawer() {
        val drawerContainer: View = findViewById(R.id.drawer_container)
        val btnBackHome: View = findViewById(R.id.btn_back_home)
        val appsGrid: GridView = findViewById(R.id.apps_grid)

        drawerController = AppsDrawerController(
            context = this,
            drawerContainer = drawerContainer,
            btnBackHome = btnBackHome,
            appsGrid = appsGrid,
            pinnedStore = pinnedStore,
            appLauncher = appLauncher,
            onShowToast = ::showToast,
            onClosed = { pinnedChanged ->
                homeContainer.visibility = View.VISIBLE
                if (pinnedChanged) {
                    rebuildPinnedCards()
                }
                cardAllApps.requestFocus()
            }
        )
    }

    /**
     * Rebuilds optional user-pinned cards in [secondaryRow] between Browser and All Apps,
     * keeping static D-pad focus links clean across the entire row.
     */
    private fun rebuildPinnedCards() {
        for (v in dynamicPinnedViews) {
            secondaryRow.removeView(v)
        }
        dynamicPinnedViews.clear()

        val pinnedPackages = pinnedStore.getPinnedPackages()
        val allAppsIndex = secondaryRow.indexOfChild(cardAllApps)
        val inflater = LayoutInflater.from(this)
        val pm = packageManager
        val iconPx = (36f * resources.displayMetrics.density).toInt().coerceIn(36, 72)

        val rowViews = ArrayList<View>(3 + pinnedPackages.size).apply {
            add(cardSettings)
            add(cardBrowser)
        }

        for (pkg in pinnedPackages) {
            val appInfo = try {
                pm.getApplicationInfo(pkg, 0)
            } catch (_: Throwable) {
                continue
            }
            val label = pm.getApplicationLabel(appInfo)?.toString()?.trim().takeUnless { it.isNullOrEmpty() } ?: pkg
            val card = inflater.inflate(R.layout.item_secondary_card, secondaryRow, false)
            card.id = View.generateViewId()
            card.findViewById<TextView>(R.id.item_title).text = label
            card.findViewById<ImageView>(R.id.item_icon).setImageDrawable(
                AppLauncher.loadSmallAppIcon(pm, pkg, iconPx)
            )
            attachFocusScale(card)
            card.setOnClickListener {
                lastFocusedHomeViewId = card.id
                if (!appLauncher.launchPackage(pkg)) {
                    showToast(getString(R.string.launch_error))
                }
            }
            secondaryRow.addView(card, allAppsIndex + dynamicPinnedViews.size)
            dynamicPinnedViews.add(card)
            rowViews.add(card)
        }

        rowViews.add(cardAllApps)

        // Wire static horizontal and upward D-pad focus links so navigation is instant and predictable.
        for (i in rowViews.indices) {
            val view = rowViews[i]
            val prev = rowViews[(i - 1 + rowViews.size) % rowViews.size]
            val next = rowViews[(i + 1) % rowViews.size]
            view.nextFocusLeftId = prev.id
            view.nextFocusRightId = next.id
            view.nextFocusUpId = if (i == 0) R.id.card_tv else R.id.card_youtube
        }
    }

    private fun attachFocusScale(view: View) {
        view.setOnFocusChangeListener { v, hasFocus ->
            if (hasFocus) {
                lastFocusedHomeViewId = v.id
            }
            val scale = if (hasFocus) 1.025f else 1.0f
            v.animate()
                .scaleX(scale)
                .scaleY(scale)
                .setDuration(110L)
                .start()
        }
    }

    private fun updateDateOnce() {
        val locale = Locale.getDefault()
        val formatted = DateFormat.getDateInstance(DateFormat.FULL, locale).format(Date())
        tvDate.text = formatted
    }

    private fun showToast(message: String) {
        mainHandler.removeCallbacks(hideToastRunnable)
        toastBanner.text = message
        toastBanner.visibility = View.VISIBLE
        mainHandler.postDelayed(hideToastRunnable, 2000L)
    }
}
