package app.myown.contacts.sync

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import java.io.ByteArrayOutputStream

/**
 * Copie d'une photo destinée au téléphone. Android n'accepte qu'environ 1 Mo par écriture dans le
 * carnet : au-delà, toute la fiche est refusée. Il réduit de toute façon les photos qu'il affiche.
 * L'original reste dans la vCard : il repart tel quel tant que la photo n'est pas changée sur le téléphone.
 */
object PhonePhoto {
    /** Loin de la limite d'Android, partagée avec tout ce que l'appli échange au même moment. */
    const val MAX_BYTES = 400 * 1024
    const val MAX_SIDE = 1080

    /** [photo] telle quelle si elle est assez petite, réduite sinon, null si l'image est illisible. */
    fun forPhone(photo: ByteArray): ByteArray? {
        if (photo.size <= MAX_BYTES) return photo
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(photo, 0, photo.size, size)
        if (size.outWidth <= 0 || size.outHeight <= 0) return null
        val image = BitmapFactory.decodeByteArray(photo, 0, photo.size, BitmapFactory.Options().apply { inSampleSize = sampleSize(size.outWidth, size.outHeight) }) ?: return null
        val scale = minOf(1f, MAX_SIDE.toFloat() / maxOf(image.width, image.height))
        // La réduction perd l'orientation notée par l'appareil photo : on tourne l'image une fois pour toutes.
        val turned = Bitmap.createBitmap(image, 0, 0, image.width, image.height, Matrix().apply { postScale(scale, scale); postRotate(rotation(photo)) }, true)
        for (quality in listOf(90, 75, 50, 25)) {
            val out = ByteArrayOutputStream()
            turned.compress(Bitmap.CompressFormat.JPEG, quality, out)
            if (out.size() <= MAX_BYTES) return out.toByteArray()
        }
        return null
    }

    /** Réduction à la lecture (puissance de deux) : évite de charger une image de 50 mégapixels en entier. */
    fun sampleSize(width: Int, height: Int): Int {
        var n = 1
        while (maxOf(width, height) / (n * 2) >= MAX_SIDE) n *= 2
        return n
    }

    private fun rotation(photo: ByteArray): Float = runCatching {
        when (ExifInterface(photo.inputStream()).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
    }.getOrDefault(0f)
}
