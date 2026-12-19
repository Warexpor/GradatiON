package io.github.stardomains3.oxproxion

import android.view.View
import android.widget.ImageView
import android.widget.TextView
import coil.dispose
import coil.load

/**
 * Character portraits for the RP screens: the saved photo when there is one, otherwise a
 * monogram (first letter on the neutral gray fill the image view already carries).
 * Shape comes from the view (ShapeableImageView), so no bitmap transforms are needed.
 */
object RpAvatars {

    fun initial(name: String): String =
        name.trim().firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString().orEmpty()

    /** Photo model for [character], or null when it has none. */
    fun photoModel(view: View, character: RpCharacter): Any? {
        // photoUri is the avatar file; a torn write must not skip the completeness check.
        if (!RpAvatarStorage.hasAvatar(view.context, character.id)) return null
        return character.photoUri?.takeIf { it.isNotBlank() }
            ?: RpAvatarStorage.avatarFile(view.context, character.id)
    }

    fun bind(image: ImageView, monogram: TextView, character: RpCharacter) {
        // One completeness check per bind: photoModel and cacheKey each ran hasAvatar
        // (recover + file open) plus avatarFile's mkdirs check, on the main thread.
        val has = RpAvatarStorage.hasAvatar(image.context, character.id)
        val file = if (has) RpAvatarStorage.avatarFile(image.context, character.id) else null
        val model = if (!has) null else character.photoUri?.takeIf { it.isNotBlank() } ?: file
        val stamp = if (has) file!!.lastModified() else character.updatedAt
        bindModel(image, monogram, model, character.name, "rp-avatar-${character.id}-$stamp")
    }

    fun bindModel(image: ImageView, monogram: TextView, model: Any?, name: String, key: String? = null) {
        monogram.text = initial(name)
        if (model == null) {
            image.dispose()
            image.setImageDrawable(null)
            monogram.visibility = View.VISIBLE
            return
        }
        // Monogram stays up until the photo lands, so a slow or failed decode never shows a blank tile.
        monogram.visibility = View.VISIBLE
        image.setImageDrawable(null)
        image.load(model) {
            crossfade(true)
            if (key != null) {
                memoryCacheKey(key)
                diskCacheKey(key)
            }
            listener(
                onSuccess = { _, _ -> monogram.visibility = View.GONE },
                onError = { _, _ -> monogram.visibility = View.VISIBLE }
            )
        }
    }
}
