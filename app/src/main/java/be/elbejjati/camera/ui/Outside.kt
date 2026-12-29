package be.elbejjati.camera.ui

import android.app.Activity
import android.app.KeyguardManager
import android.app.StatusBarManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.net.wifi.WifiNetworkSuggestion
import android.os.PersistableBundle
import android.os.storage.StorageManager
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.net.toUri
import be.elbejjati.camera.CameraTile
import be.elbejjati.camera.R
import be.elbejjati.camera.model.CodeContent
import be.elbejjati.camera.model.WifiSecurity
import java.time.LocalDate

/** Ouvre les autres apps et les réglages d'Android. Téléphone verrouillé, il demande d'abord de le déverrouiller. */
class Outside(private val activity: Activity) {
    private val keyguard = activity.getSystemService(KeyguardManager::class.java)

    fun backupName(): String = "${activity.getString(R.string.backup_file)}-${LocalDate.now()}.json"

    /** @return le message à montrer, ou null quand tout va bien. */
    fun open(effect: Effect): NoteKind? = when (effect) {
        is Effect.ShowPhoto -> start(photo(MediaStore.ACTION_REVIEW, effect.uri), photo(Intent.ACTION_VIEW, effect.uri))
        is Effect.SharePhoto -> start(Intent.createChooser(sending(JPEG, effect.uri), null))
        is Effect.OpenCode -> open(effect.code)
        is Effect.OpenLens -> lens(effect.photo)
        is Effect.ShareJournal -> start(Intent.createChooser(sending(TEXT, effect.copy), null))
        Effect.ChooseLanguage -> start(Intent(Settings.ACTION_APP_LOCALE_SETTINGS, thisApp()))
        Effect.AppSettings -> start(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, thisApp()))
        Effect.StorageSettings -> start(Intent(StorageManager.ACTION_MANAGE_STORAGE), Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS))
        Effect.AddTile -> addTile()
        else -> null
    }

    /** L'écran de Google qui reçoit les images change de nom d'une version à l'autre : c'est le téléphone qui le donne. */
    private fun lens(photo: Uri): NoteKind? {
        val send = sending(JPEG, photo)
        val flags = PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
        val doors = listOf(GOOGLE, LENS)
            .flatMap { activity.packageManager.queryIntentActivities(Intent(send).setPackage(it), flags) }
            .map { it.activityInfo }
            .filter { it.exported && (it.packageName == LENS || it.name.contains("lens", ignoreCase = true)) }
            .map { Intent(send).setClassName(it.packageName, it.name) }
        // Sans écran de ce nom, l'app Google montre elle-même où elle accepte l'image.
        return start(*doors.toTypedArray(), Intent(send).setPackage(GOOGLE))
    }

    /** Un fichier prêté à l'app choisie, et à elle seule. */
    private fun sending(type: String, file: Uri) = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, file)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = ClipData.newUri(activity.contentResolver, null, file) }

    private fun open(code: CodeContent): NoteKind? = when (code) {
        is CodeContent.Link -> start(Intent(Intent.ACTION_VIEW, code.url.toUri()).addCategory(Intent.CATEGORY_BROWSABLE))
        is CodeContent.Wifi -> join(code)
        is CodeContent.Matter -> start(Intent(Intent.ACTION_VIEW, code.raw.toUri()).setPackage(GOOGLE_SERVICES))
        is CodeContent.Phone -> start(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", code.number, null)))
        is CodeContent.Mail -> start(Intent(Intent.ACTION_SENDTO, code.raw.toUri()))
        is CodeContent.Place -> start(Intent(Intent.ACTION_VIEW, code.raw.toUri()))
        is CodeContent.Text -> copy(code.raw, secret = false)
    }

    /** Android demande lui-même l'accord avant d'ajouter le réseau. */
    private fun join(wifi: CodeContent.Wifi): NoteKind? {
        val password = wifi.password
        val network = try {
            WifiNetworkSuggestion.Builder().setSsid(wifi.name).setIsHiddenSsid(wifi.hidden).apply {
                when (wifi.security) {
                    WifiSecurity.WPA -> setWpa2Passphrase(password.orEmpty())
                    WifiSecurity.SAE -> setWpa3Passphrase(password.orEmpty())
                    WifiSecurity.OPEN, WifiSecurity.WEP -> Unit
                }
            }.build()
        } catch (_: IllegalArgumentException) {
            // Un mot de passe qu'Android refuse d'écrire lui-même : au moins, on peut le coller.
            return copy(password.orEmpty(), secret = true)
        }
        if (wifi.security == WifiSecurity.WEP) return copy(password.orEmpty(), secret = true)
        return start(Intent(Settings.ACTION_WIFI_ADD_NETWORKS).putParcelableArrayListExtra(Settings.EXTRA_WIFI_NETWORK_LIST, arrayListOf(network)))
    }

    private fun copy(text: String, secret: Boolean): NoteKind {
        val clip = ClipData.newPlainText(activity.getString(R.string.app_name), text)
        // Un mot de passe ne s'affiche pas dans la bulle qu'Android montre après une copie.
        if (secret) clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        return NoteKind.COPIED
    }

    private fun photo(action: String, uri: Uri) = Intent(action).setDataAndType(uri, JPEG).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    private fun thisApp() = Uri.fromParts("package", activity.packageName, null)

    /** Essaie chaque façon dans l'ordre. */
    private fun start(vararg intents: Intent): NoteKind? {
        if (keyguard.isKeyguardLocked) {
            keyguard.requestDismissKeyguard(
                activity,
                object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() {
                        launch(intents.toList())
                    }
                },
            )
            return null
        }
        return if (launch(intents.toList())) null else NoteKind.NO_APP
    }

    private fun launch(intents: List<Intent>): Boolean = intents.any {
        try {
            activity.startActivity(it)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            // Une app qui refuse d'être ouverte par les autres vaut une app absente.
            false
        }
    }

    private fun addTile(): NoteKind? {
        val bar = activity.getSystemService(StatusBarManager::class.java)
        bar.requestAddTileService(
            ComponentName(activity, CameraTile::class.java), activity.getString(R.string.app_name),
            Icon.createWithResource(activity, R.drawable.ic_tile), activity.mainExecutor,
        ) {}
        return null
    }

    private companion object {
        const val JPEG = "image/jpeg"
        const val TEXT = "text/plain"
        const val GOOGLE = "com.google.android.googlequicksearchbox"
        const val LENS = "com.google.ar.lens"
        const val GOOGLE_SERVICES = "com.google.android.gms"
    }
}
