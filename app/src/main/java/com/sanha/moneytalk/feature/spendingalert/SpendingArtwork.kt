package com.sanha.moneytalk.feature.spendingalert

import android.animation.ValueAnimator
import android.content.ContentResolver
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import androidx.annotation.RequiresApi
import com.sanha.moneytalk.R
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** 원본 URI를 보관하지 않고 선택한 GIF 한 개만 백업에서 제외되는 내부 경로에 복사한다. */
internal class SpendingArtwork(val drawable: Drawable, val fullBleed: Boolean) {
    companion object {
        private const val MAX_BYTES = 6 * 1024 * 1024
        private const val MAX_EDGE = 2048

        fun customFile(context: Context) = File(context.noBackupFilesDir, "spending_background.gif")

        @RequiresApi(28)
        fun importGif(context: Context, uri: Uri): Boolean {
            if (uri.scheme != ContentResolver.SCHEME_CONTENT) return false
            val temp = File.createTempFile("spending", ".tmp", context.noBackupFilesDir)
            try {
                val input = context.contentResolver.openInputStream(uri) ?: return false
                input.use { source ->
                    temp.outputStream().use { out ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        var total = 0
                        while (true) {
                            val count = source.read(buffer)
                            if (count <= 0) break
                            total += count
                            if (total > MAX_BYTES) return false
                            out.write(buffer, 0, count)
                        }
                    }
                }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(temp.absolutePath, bounds)
                if (bounds.outMimeType != "image/gif" || bounds.outWidth !in 1..MAX_EDGE ||
                    bounds.outHeight !in 1..MAX_EDGE || decode(temp) !is AnimatedImageDrawable
                ) return false
                Files.move(temp.toPath(), customFile(context).toPath(), StandardCopyOption.ATOMIC_MOVE)
                return true
            } finally {
                temp.delete()
            }
        }

        @RequiresApi(28)
        private fun decode(file: File): Drawable =
            ImageDecoder.decodeDrawable(ImageDecoder.createSource(file)) { decoder, info, _ ->
                val width = info.size.width
                val height = info.size.height
                val scale = 1080f / maxOf(width, height)
                if (scale < 1f) {
                    decoder.setTargetSize((width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1))
                }
            }

        fun load(context: Context, scene: WalletScene, animated: Boolean): SpendingArtwork {
            val (motion, still) = when (scene) {
                WalletScene.DELIVERY -> R.raw.spending_delivery to R.drawable.spending_delivery_still
                WalletScene.SHOPPING -> R.raw.spending_shopping to R.drawable.spending_shopping_still
                WalletScene.CAFE -> R.raw.spending_cafe to R.drawable.spending_cafe_still
                WalletScene.WALLET -> R.raw.spending_wallet to R.drawable.spending_wallet_still
            }
            if (animated && Build.VERSION.SDK_INT >= 28 && ValueAnimator.areAnimatorsEnabled()) {
                val custom = customFile(context)
                try {
                    val fullBleed = custom.isFile
                    val image = if (fullBleed) decode(custom) else {
                        ImageDecoder.decodeDrawable(ImageDecoder.createSource(context.resources, motion))
                    }
                    if (image is AnimatedImageDrawable) {
                        image.repeatCount = if (fullBleed) AnimatedImageDrawable.REPEAT_INFINITE else 0
                        return SpendingArtwork(image, fullBleed)
                    }
                } catch (_: IOException) {
                    // 파일 교체 중 읽을 수 없으면 정적 캐릭터를 표시한다.
                }
            }
            return SpendingArtwork(requireNotNull(context.getDrawable(still)), false)
        }
    }
}
