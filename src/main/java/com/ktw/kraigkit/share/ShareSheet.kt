package com.ktw.kraigkit.share

import android.app.Activity
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.service.chooser.ChooserAction
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import java.io.File

/** The kit's FileProvider (its own class, so a host's FileProvider never clashes in the merged manifest). */
class KraigShareFileProvider : FileProvider()

/** The card files of one share (PNGs the host drew, written with [ShareSheet.writeCard]). */
data class ShareCards(val wide: File? = null, val vertical: File? = null)

/**
 * Save Image in the share sheet (Android 14+ custom action; iOS's Save Image row): the wide card
 * goes to `Pictures/<album>` through MediaStore, which needs no permission. Host copy and names.
 */
data class SaveImageOption(
    val label: String,
    val savedMessage: String,
    val failedMessage: String,
    val album: String,
    val fileName: String,
)

/** What the share sheet reports back (iOS KraigShare's share log): no text, links or tokens. */
sealed class ShareEvent {
    abstract val tag: String

    data class Chosen(override val tag: String, val destination: ShareDestination, val packageName: String?) : ShareEvent()
    data class ImageSaved(override val tag: String, val succeeded: Boolean) : ShareEvent()
}

/** The host's listener for [ShareEvent]s (set once, e.g. in `Application.onCreate`). */
object ShareEvents {
    @Volatile
    var listener: ((ShareEvent) -> Unit)? = null

    internal fun post(event: ShareEvent) {
        listener?.invoke(event)
    }
}

/**
 * KraigShare's share sheet on Android ([A25]): one `ACTION_SEND` with the [SharePlan]'s default
 * text and card, a per-package replacement for every known target (its own `ct` and card), the
 * chosen-target report, and Save Image on Android 14+. The host builds the plan and draws the cards.
 */
object ShareSheet {
    const val directoryName = "kraigkit_share"
    internal const val EXTRA_TAG = "com.ktw.kraigkit.share.TAG"
    internal const val EXTRA_FILE = "com.ktw.kraigkit.share.FILE"
    internal const val EXTRA_ALBUM = "com.ktw.kraigkit.share.ALBUM"
    internal const val EXTRA_FILE_NAME = "com.ktw.kraigkit.share.FILE_NAME"
    internal const val EXTRA_SAVED = "com.ktw.kraigkit.share.SAVED"
    internal const val EXTRA_FAILED = "com.ktw.kraigkit.share.FAILED"

    fun directory(context: Context): File = File(context.cacheDir, directoryName)

    fun authority(context: Context): String = context.packageName + ".kraigkit.share"

    /** Writes [png] as `cache/kraigkit_share/<name>.png` (replacing an older card). Null if it can't. */
    fun writeCard(context: Context, name: String, png: ByteArray): File? = runCatching {
        val dir = directory(context).apply { mkdirs() }
        File(dir, ShareFileNames.safe(name) + ".png").apply { writeBytes(png) }
    }.getOrNull()

    /**
     * Opens the system share sheet. [tag] names the share in [ShareEvent]s ("score", "app").
     * Returns false (and opens nothing) if no activity can take the share.
     */
    fun present(activity: Activity, plan: SharePlan, cards: ShareCards, tag: String, saveImage: SaveImageOption? = null): Boolean {
        val wide = cards.wide?.let { uriFor(activity, it) }
        val vertical = cards.vertical?.let { uriFor(activity, it) }
        fun uri(kind: ShareImageKind): Uri? = when (kind) {
            ShareImageKind.wide -> wide ?: vertical
            ShareImageKind.vertical -> vertical ?: wide
            ShareImageKind.none -> null
        }

        val defaultUri = uri(plan.default.image)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = if (defaultUri != null) "image/png" else "text/plain"
            putExtra(Intent.EXTRA_TEXT, plan.default.text)
            putExtra(Intent.EXTRA_SUBJECT, plan.title)
            putExtra(Intent.EXTRA_TITLE, plan.title)
            if (defaultUri != null) {
                putExtra(Intent.EXTRA_STREAM, defaultUri)
                clipData = ClipData.newUri(activity.contentResolver, plan.altText, defaultUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        val replacements = Bundle()
        for ((pkg, content) in plan.byPackage) {
            val image = uri(content.image)
            replacements.putBundle(
                pkg,
                Bundle().apply {
                    putString(Intent.EXTRA_TEXT, content.text)
                    if (image != null) putParcelable(Intent.EXTRA_STREAM, image)
                },
            )
            // A replaced card isn't in the intent's ClipData, so grant it to that target directly.
            if (image != null && image != defaultUri) {
                runCatching { activity.grantUriPermission(pkg, image, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            }
        }

        val chosen = PendingIntent.getBroadcast(
            activity,
            REQUEST_CHOSEN,
            Intent(activity, ShareChosenReceiver::class.java).putExtra(EXTRA_TAG, tag),
            PendingIntent.FLAG_UPDATE_CURRENT or mutableFlag(),
        )
        val chooser = Intent.createChooser(send, plan.title, chosen.intentSender).apply {
            putExtra(Intent.EXTRA_REPLACEMENT_EXTRAS, replacements)
        }
        val saveFile = cards.wide ?: cards.vertical
        if (saveImage != null && saveFile != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            chooser.putExtra(Intent.EXTRA_CHOOSER_CUSTOM_ACTIONS, arrayOf(saveAction(activity, saveImage, saveFile, tag)))
        }
        return try {
            activity.startActivity(chooser)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    private fun uriFor(context: Context, file: File): Uri? =
        runCatching { FileProvider.getUriForFile(context, authority(context), file) }.getOrNull()

    private fun mutableFlag(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun saveAction(context: Context, option: SaveImageOption, file: File, tag: String): ChooserAction {
        val intent = Intent(context, ShareSaveImageReceiver::class.java)
            .putExtra(EXTRA_TAG, tag)
            .putExtra(EXTRA_FILE, file.absolutePath)
            .putExtra(EXTRA_ALBUM, option.album)
            .putExtra(EXTRA_FILE_NAME, option.fileName)
            .putExtra(EXTRA_SAVED, option.savedMessage)
            .putExtra(EXTRA_FAILED, option.failedMessage)
        val pending = PendingIntent.getBroadcast(
            context, REQUEST_SAVE, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return ChooserAction.Builder(Icon.createWithResource(context, android.R.drawable.ic_menu_save), option.label, pending).build()
    }

    private const val REQUEST_CHOSEN = 0x5A1
    private const val REQUEST_SAVE = 0x5A2
}

/** File names the kit writes and saves: letters, digits, `-`, `_`, `.` only. */
object ShareFileNames {
    fun safe(name: String): String =
        name.map { if (it.isLetterOrDigit() || it == '-' || it == '_' || it == '.') it else '_' }
            .joinToString("").trim('.').ifEmpty { "card" }.take(64)

    /** True when [file] is inside [directory] (Save Image only copies the kit's own cards). */
    fun isInside(file: File, directory: File): Boolean =
        runCatching { file.canonicalFile.toPath().startsWith(directory.canonicalFile.toPath()) }.getOrDefault(false)
}

/** The share sheet's chosen-target report → [ShareEvent.Chosen]. */
class ShareChosenReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val component = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_CHOSEN_COMPONENT, ComponentName::class.java)
        val pkg = component?.packageName
        ShareEvents.post(ShareEvent.Chosen(intent.getStringExtra(ShareSheet.EXTRA_TAG).orEmpty(), ShareTargets.known.destination(pkg), pkg))
    }
}

/** Save Image: copies the kit's card into `Pictures/<album>` (MediaStore, no permission) and says so. */
class ShareSaveImageReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val tag = intent.getStringExtra(ShareSheet.EXTRA_TAG).orEmpty()
        val file = intent.getStringExtra(ShareSheet.EXTRA_FILE)?.let(::File)
        val ok = file != null && ShareFileNames.isInside(file, ShareSheet.directory(context)) && file.isFile &&
            save(
                context,
                file,
                ShareFileNames.safe(intent.getStringExtra(ShareSheet.EXTRA_ALBUM).orEmpty()),
                ShareFileNames.safe(intent.getStringExtra(ShareSheet.EXTRA_FILE_NAME).orEmpty()),
            )
        val message = intent.getStringExtra(if (ok) ShareSheet.EXTRA_SAVED else ShareSheet.EXTRA_FAILED)
        if (!message.isNullOrBlank()) Toast.makeText(context.applicationContext, message, Toast.LENGTH_SHORT).show()
        ShareEvents.post(ShareEvent.ImageSaved(tag, ok))
    }

    private fun save(context: Context, file: File, album: String, fileName: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, if (fileName.endsWith(".png")) fileName else "$fileName.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/" + album)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = runCatching {
            resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
        }.getOrNull() ?: return false
        return runCatching {
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } } ?: error("no stream")
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            true
        }.getOrElse {
            runCatching { resolver.delete(uri, null, null) }
            false
        }
    }
}
