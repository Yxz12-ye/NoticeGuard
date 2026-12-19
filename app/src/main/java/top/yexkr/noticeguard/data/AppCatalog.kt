package top.yexkr.noticeguard.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import top.yexkr.noticeguard.engine.chatApps
import java.text.Collator

internal const val APP_LIST_PERMISSION = "com.android.permission.GET_INSTALLED_APPS"

internal data class InstalledApp(val pkg: String, val label: String, val system: Boolean)

internal data class AppCatalog(val apps: List<InstalledApp>, val needsPermission: Boolean = false) {
    val byPackage = apps.associateBy { it.pkg }
    val noUserApps = apps.none { !it.system }
}

// Called on the I/O dispatcher only while the user is choosing notification sources.
internal fun Context.readAppCatalog(): AppCatalog {
    val pm = packageManager
    val permission = try {
        pm.getPermissionInfo(APP_LIST_PERMISSION, 0)
    } catch (_: PackageManager.NameNotFoundException) { null }
    catch (_: SecurityException) { return AppCatalog(emptyList()) }
    val runtime = permission != null && (permission.packageName == "com.lbe.security.miui" ||
        permission.protection == PermissionInfo.PROTECTION_DANGEROUS)
    if (runtime && checkSelfPermission(APP_LIST_PERMISSION) != PackageManager.PERMISSION_GRANTED) {
        return AppCatalog(emptyList(), needsPermission = true)
    }
    val installed = try {
        pm.getInstalledApplications(0)
    } catch (_: SecurityException) { return AppCatalog(emptyList()) }
    val collator = Collator.getInstance()
    val apps = installed.asSequence().filter { it.packageName != packageName }
        .map { info ->
            val label = runCatching { info.loadLabel(pm).toString().trim() }.getOrNull()
            InstalledApp(info.packageName, label?.takeIf { it.isNotBlank() } ?: info.packageName,
                info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0)
        }.sortedWith(compareBy<InstalledApp> { it.system }.thenByDescending { it.pkg in chatApps }
            .thenBy(collator) { it.label }.thenBy { it.pkg }).toList()
    return AppCatalog(apps)
}

internal fun AppCatalog.choices(saved: List<MonitoredApp>, selectedOnly: Boolean, query: String): List<MonitoredApp> {
    val term = query.trim()
    fun matches(label: String, pkg: String) = label.contains(term, ignoreCase = true) || pkg.contains(term, ignoreCase = true)
    // Keep previously selected apps manageable even when the OS hides them or they were removed.
    if (selectedOnly) return saved.filter { it.enabled }.mapNotNull { app ->
        val label = byPackage[app.pkg]?.label ?: app.label
        if (matches(label, app.pkg)) app.copy(label = label) else null
    }
    val existing = saved.associateBy { it.pkg }
    return apps.mapNotNull { app ->
        if (!matches(app.label, app.pkg)) null
        else existing[app.pkg]?.copy(label = app.label) ?: MonitoredApp(app.pkg, app.label)
    }
}
