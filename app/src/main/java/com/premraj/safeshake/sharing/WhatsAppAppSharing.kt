package com.premraj.safeshake.sharing

import android.content.Context
import android.content.Intent
import android.net.Uri

/** User-initiated app sharing; never launches from an SOS service or a worker. */
object WhatsAppAppSharing {
    const val PACKAGE_NAME = "com.whatsapp"

    enum class Target(val packageName: String, val label: String) {
        REGULAR(PACKAGE_NAME, "WhatsApp"),
        BUSINESS("com.whatsapp.w4b", "WhatsApp Business"),
    }

    fun installed(context: Context, target: Target = Target.REGULAR): Boolean = try {
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageInfo(target.packageName, 0)
        info.applicationInfo?.enabled == true
    } catch (_: android.content.pm.PackageManager.NameNotFoundException) { false }
      catch (_: RuntimeException) { false }

    fun availableTargets(context: Context): List<Target> = Target.entries.filter { installed(context, it) }

    fun text(message: String, phone: String? = null, target: Target = Target.REGULAR): Intent =
        if (phone != null) Intent(Intent.ACTION_VIEW, Uri.parse(requireNotNull(WhatsAppSharePolicy.chatUrl(phone, message)) {
            "WhatsApp needs a full international contact number."
        })).setPackage(target.packageName)
        else Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, message.take(4096)).setPackage(target.packageName)

    fun photo(context: Context, id: String, caption: String, target: Target = Target.REGULAR): Intent =
        PhotoSharing.contentIntent(context, id, caption.take(1000)).setPackage(target.packageName)
}
