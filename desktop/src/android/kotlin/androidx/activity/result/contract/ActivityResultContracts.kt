package androidx.activity.result.contract

import android.net.Uri
import androidx.activity.result.DesktopContract
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.pickFile

object ActivityResultContracts {
    class OpenDocument : DesktopContract<Array<String>, Uri?> {
        override fun run(input: Array<String>) = pickFile("MikeTune")
    }

    class GetContent : DesktopContract<String, Uri?> {
        override fun run(input: String) = pickFile("MikeTune")
    }

    class CreateDocument(@Suppress("unused") val mime: String = "*/*") : DesktopContract<String, Uri?> {
        override fun run(input: String) = pickFile("MikeTune", save = true, suggested = input)
    }

    class PickVisualMedia : DesktopContract<PickVisualMediaRequest, Uri?> {
        override fun run(input: PickVisualMediaRequest) = pickFile("MikeTune", extensions = listOf(".png", ".jpg", ".jpeg", ".webp"))
        sealed interface VisualMediaType
        data object ImageOnly : VisualMediaType
        data object ImageAndVideo : VisualMediaType
    }

    class RequestPermission : DesktopContract<String, Boolean> {
        override fun run(input: String) = true
    }
}
