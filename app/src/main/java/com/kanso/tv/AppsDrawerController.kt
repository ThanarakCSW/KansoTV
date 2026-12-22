package com.kanso.tv

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.GridView
import android.widget.ImageView
import android.widget.TextView
import java.util.concurrent.Executors

/**
 * On-demand All Apps drawer. Queries PackageManager and loads downscaled icons only while open,
 * and releases all cached entries immediately on close or memory trim.
 */
class AppsDrawerController(
    private val context: Context,
    private val drawerContainer: View,
    private val btnBackHome: View,
    private val appsGrid: GridView,
    private val pinnedStore: PinnedAppsStore,
    private val appLauncher: AppLauncher,
    private val onShowToast: (String) -> Unit,
    private val onClosed: (pinnedChanged: Boolean) -> Unit
) {

    data class AppEntry(
        val label: String,
        val packageName: String,
        val activityName: String
    )

    private val pm: PackageManager = context.packageManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val iconSizePx = (48f * context.resources.displayMetrics.density).toInt().coerceIn(48, 96)

    // Lazy single-thread executor; created only when needed and kept idle when closed.
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "KansoAppsLoader").apply { priority = Thread.NORM_PRIORITY - 1 }
    }

    private var iconCache: LruCache<String, Drawable>? = null
    private var entries: List<AppEntry> = emptyList()
    private var pinnedChanged = false
    private var isOpen = false
    private var generation = 0

    private val adapter = AppsAdapter()

    init {
        appsGrid.adapter = adapter
        btnBackHome.setOnClickListener { close() }

        appsGrid.setOnItemClickListener { _, _, position, _ ->
            val entry = entries.getOrNull(position) ?: return@setOnItemClickListener
            if (!appLauncher.launchComponent(entry.packageName, entry.activityName)) {
                if (!appLauncher.launchPackage(entry.packageName)) {
                    onShowToast(context.getString(R.string.launch_error))
                }
            }
        }

        appsGrid.setOnItemLongClickListener { _, _, position, _ ->
            val entry = entries.getOrNull(position) ?: return@setOnItemLongClickListener true
            togglePin(entry)
            true
        }

        appsGrid.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN &&
                (keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_INFO)
            ) {
                val pos = appsGrid.selectedItemPosition
                val entry = entries.getOrNull(pos)
                if (entry != null) {
                    togglePin(entry)
                    return@setOnKeyListener true
                }
            }
            false
        }
    }

    fun isOpened(): Boolean = isOpen

    fun open() {
        isOpen = true
        pinnedChanged = false
        generation++
        val currentGen = generation

        if (iconCache == null) {
            iconCache = LruCache(28)
        }

        drawerContainer.visibility = View.VISIBLE
        btnBackHome.requestFocus()

        executor.execute {
            val loaded = queryLaunchableApps()
            mainHandler.post {
                if (!isOpen || currentGen != generation) return@post
                entries = loaded
                adapter.notifyDataSetChanged()
                if (entries.isNotEmpty()) {
                    appsGrid.requestFocus()
                    appsGrid.setSelection(0)
                }
            }
        }
    }

    fun close() {
        if (!isOpen) return
        isOpen = false
        generation++
        drawerContainer.visibility = View.GONE
        val changed = pinnedChanged
        releaseMemory()
        onClosed(changed)
    }

    fun releaseMemory() {
        if (!isOpen) {
            entries = emptyList()
            adapter.notifyDataSetChanged()
        }
        iconCache?.evictAll()
        iconCache = null
    }

    fun shutdown() {
        releaseMemory()
        executor.shutdownNow()
    }

    private fun togglePin(entry: AppEntry) {
        when (pinnedStore.toggle(entry.packageName)) {
            PinnedAppsStore.ToggleResult.ADDED -> {
                pinnedChanged = true
                onShowToast("${entry.label} — ${context.getString(R.string.pin_added)}")
            }
            PinnedAppsStore.ToggleResult.REMOVED -> {
                pinnedChanged = true
                onShowToast("${entry.label} — ${context.getString(R.string.pin_removed)}")
            }
            PinnedAppsStore.ToggleResult.LIMIT_REACHED -> {
                onShowToast(context.getString(R.string.pin_limit))
            }
        }
        adapter.notifyDataSetChanged()
    }

    private fun queryLaunchableApps(): List<AppEntry> {
        val byPackage = LinkedHashMap<String, AppEntry>(32)
        val selfPkg = context.packageName

        val leanbackIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        collectActivities(leanbackIntent, selfPkg, byPackage)

        val standardIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        collectActivities(standardIntent, selfPkg, byPackage)

        return byPackage.values.sortedBy { it.label.lowercase() }
    }

    @Suppress("DEPRECATION")
    private fun collectActivities(
        intent: Intent,
        selfPkg: String,
        target: MutableMap<String, AppEntry>
    ) {
        val resolved = try {
            pm.queryIntentActivities(intent, 0)
        } catch (_: Throwable) {
            emptyList()
        }
        for (info in resolved) {
            val activityInfo = info.activityInfo ?: continue
            val pkg = activityInfo.packageName ?: continue
            if (pkg == selfPkg || target.containsKey(pkg)) continue
            val label = info.loadLabel(pm)?.toString()?.trim().takeUnless { it.isNullOrEmpty() } ?: pkg
            target[pkg] = AppEntry(
                label = label,
                packageName = pkg,
                activityName = activityInfo.name
            )
        }
    }

    private inner class AppsAdapter : BaseAdapter() {
        private val inflater = LayoutInflater.from(context)

        override fun getCount(): Int = entries.size
        override fun getItem(position: Int): AppEntry = entries[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val view = convertView ?: inflater.inflate(R.layout.item_app_grid, parent, false)
            val holder = (view.tag as? ViewHolder) ?: ViewHolder(
                icon = view.findViewById(R.id.app_icon),
                name = view.findViewById(R.id.app_name),
                star = view.findViewById(R.id.app_pin_star)
            ).also { view.tag = it }

            val entry = entries[position]
            holder.boundPackage = entry.packageName
            holder.name.text = entry.label
            holder.star.setImageResource(
                if (pinnedStore.isPinned(entry.packageName)) R.drawable.ic_star_filled
                else R.drawable.ic_star_outline
            )
            holder.star.setOnClickListener { togglePin(entry) }

            val cached = iconCache?.get(entry.packageName)
            if (cached != null) {
                holder.icon.setImageDrawable(cached)
            } else {
                holder.icon.setImageDrawable(null)
                val currentGen = generation
                executor.execute {
                    val icon = AppLauncher.loadSmallAppIcon(pm, entry.packageName, iconSizePx)
                    mainHandler.post {
                        if (!isOpen || currentGen != generation) return@post
                        if (icon != null) {
                            iconCache?.put(entry.packageName, icon)
                        }
                        if (holder.boundPackage == entry.packageName) {
                            holder.icon.setImageDrawable(icon)
                        }
                    }
                }
            }
            return view
        }
    }

    private class ViewHolder(
        val icon: ImageView,
        val name: TextView,
        val star: ImageView,
        var boundPackage: String? = null
    )
}
