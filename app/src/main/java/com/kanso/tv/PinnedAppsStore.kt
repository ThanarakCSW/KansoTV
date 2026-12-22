package com.kanso.tv

import android.content.Context

/**
 * Persists optional extra pinned app packages (up to [MAX_PINNED]) using SharedPreferences.
 */
class PinnedAppsStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getPinnedPackages(): List<String> =
        parsePinnedPackages(prefs.getString(KEY_PINNED, null))

    fun isPinned(packageName: String): Boolean =
        getPinnedPackages().contains(packageName)

    /**
     * Toggles [packageName] in the pinned list.
     * Returns [ToggleResult.ADDED], [ToggleResult.REMOVED], or [ToggleResult.LIMIT_REACHED].
     */
    fun toggle(packageName: String): ToggleResult {
        val current = getPinnedPackages().toMutableList()
        if (current.remove(packageName)) {
            save(current)
            return ToggleResult.REMOVED
        }
        if (current.size >= MAX_PINNED) {
            return ToggleResult.LIMIT_REACHED
        }
        current.add(packageName)
        save(current)
        return ToggleResult.ADDED
    }

    private fun save(packages: List<String>) {
        prefs.edit().putString(KEY_PINNED, serializePinnedPackages(packages)).apply()
    }

    enum class ToggleResult {
        ADDED,
        REMOVED,
        LIMIT_REACHED
    }

    companion object {
        private const val PREFS_NAME = "kanso_tv_prefs"
        private const val KEY_PINNED = "pinned_packages"
        const val MAX_PINNED = 3

        internal fun parsePinnedPackages(raw: String?): List<String> {
            if (raw.isNullOrBlank()) return emptyList()
            return raw.split(',')
                .asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .take(MAX_PINNED)
                .toList()
        }

        internal fun serializePinnedPackages(packages: List<String>): String =
            packages.asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .take(MAX_PINNED)
                .joinToString(",")
    }
}
