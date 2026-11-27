package com.questtune.quest3s.library

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import com.questtune.quest3s.model.AppEntry
import com.questtune.quest3s.model.AppSourceType

interface AppLibraryRepository {
    fun loadLaunchableApps(): List<AppEntry>
}

interface AppLauncher {
    fun launch(packageName: String): Boolean
}

/**
 * Descobre apps iniciáveis no visor (tanto da loja Meta quanto instalados via sideload quando visíveis)
 * usando PackageManager sem exigir conta ou serviço externo.
 */
class PackageManagerAppLibraryRepository(
    private val context: Context
) : AppLibraryRepository {

    override fun loadLaunchableApps(): List<AppEntry> {
        val pm = context.packageManager
        val selfPackage = context.packageName
        val discovered = linkedMapOf<String, AppEntry>()

        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val vrIntent = Intent(Intent.ACTION_MAIN).addCategory("com.oculus.intent.category.VR")

        queryActivities(pm, vrIntent).forEach { resolveInfo ->
            val pkg = resolveInfo.activityInfo?.packageName ?: return@forEach
            if (pkg == selfPackage) return@forEach
            val label = resolveInfo.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() } ?: pkg
            discovered[pkg] = AppEntry(
                packageName = pkg,
                label = label,
                sourceType = detectSourceType(pm, pkg),
                isVrActivity = true
            )
        }

        queryActivities(pm, launcherIntent).forEach { resolveInfo ->
            val pkg = resolveInfo.activityInfo?.packageName ?: return@forEach
            if (pkg == selfPackage || discovered.containsKey(pkg)) return@forEach
            val label = resolveInfo.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() } ?: pkg
            discovered[pkg] = AppEntry(
                packageName = pkg,
                label = label,
                sourceType = detectSourceType(pm, pkg),
                isVrActivity = false
            )
        }

        return discovered.values.sortedBy { it.label.lowercase() }
    }

    @Suppress("DEPRECATION")
    private fun queryActivities(pm: PackageManager, intent: Intent) =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            pm.queryIntentActivities(intent, 0)
        }

    @Suppress("DEPRECATION")
    private fun detectSourceType(pm: PackageManager, packageName: String): AppSourceType {
        val installer = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                pm.getInstallSourceInfo(packageName).installingPackageName
            } else {
                pm.getInstallerPackageName(packageName)
            }
        }.getOrNull()

        if (!installer.isNullOrBlank()) {
            val normalized = installer.lowercase()
            return when {
                normalized.contains("oculus") || normalized.contains("meta") || normalized.contains("horizon") ->
                    AppSourceType.STORE_OR_SYSTEM
                else -> AppSourceType.SIDELOADED
            }
        }

        val appInfo = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                pm.getApplicationInfo(packageName, 0)
            }
        }.getOrNull()

        return if (appInfo != null && (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0) {
            AppSourceType.STORE_OR_SYSTEM
        } else {
            AppSourceType.SIDELOADED
        }
    }
}

class AndroidAppLauncher(
    private val context: Context
) : AppLauncher {
    override fun launch(packageName: String): Boolean {
        val pm = context.packageManager
        val launchIntent = pm.getLaunchIntentForPackage(packageName)
            ?: Intent(Intent.ACTION_MAIN)
                .addCategory("com.oculus.intent.category.VR")
                .setPackage(packageName)
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(launchIntent)
            true
        }.getOrDefault(false)
    }
}
