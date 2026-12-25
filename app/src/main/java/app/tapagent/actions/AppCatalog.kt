package app.tapagent.actions

import android.content.Context
import android.content.Intent
import android.content.pm.ResolveInfo

/** Yüklü uygulamaları (başlatma simgesi olanları) listeler ve paket adıyla açar. */
class AppCatalog(private val context: Context) {
    fun installed(): List<InstalledApp> {
        val intent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved: List<ResolveInfo> = try {
            context.packageManager.queryIntentActivities(intent, 0)
        } catch (t: Throwable) {
            emptyList()
        }
        val seen = LinkedHashMap<String, InstalledApp>()
        for (info in resolved) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (pkg == context.packageName) continue
            val label = try {
                info.loadLabel(context.packageManager).toString().trim()
            } catch (t: Throwable) {
                ""
            }
            if (label.isNotEmpty() && !seen.containsKey(pkg)) seen[pkg] = InstalledApp(label, pkg)
        }
        return seen.values.toList()
    }

    fun launch(packageName: String): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        return try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            context.startActivity(intent)
            true
        } catch (t: Throwable) {
            false
        }
    }
}
