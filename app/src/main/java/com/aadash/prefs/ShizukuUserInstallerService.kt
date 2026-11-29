package com.aadash.prefs

import android.os.Binder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import androidx.annotation.Keep
import java.io.File

/**
 * UserService, запускаемый внутри процесса Shizuku (shell/root) с правом INSTALL_PACKAGES.
 * Позволяет устанавливать APK с реальным installerPackageName (com.android.vending).
 */
@Keep
class ShizukuUserInstallerService : Binder() {

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        if (code == TRANSACTION_INSTALL) {
            data.enforceInterface(DESCRIPTOR)
            val pfd = ParcelFileDescriptor.CREATOR.createFromParcel(data)
            val size = data.readLong()
            val installerPkg = data.readString() ?: "com.android.vending"
            val res = installFromFd(pfd, size, installerPkg)
            reply?.writeNoException()
            reply?.writeString(res)
            return true
        }
        return super.onTransact(code, data, reply, flags)
    }

    private fun installFromFd(pfd: ParcelFileDescriptor, size: Long, installerPkg: String): String {
        var tempFile: File? = null
        return try {
            val process = if (size > 0L) {
                ProcessBuilder("pm", "install", "-r", "-i", installerPkg, "-S", size.toString())
                    .redirectErrorStream(true)
                    .start()
            } else {
                val tmp = File("/data/local/tmp/aadash_update_${System.currentTimeMillis()}.apk")
                tempFile = tmp
                ParcelFileDescriptor.AutoCloseInputStream(pfd).use { input ->
                    tmp.outputStream().use { output -> input.copyTo(output) }
                }
                ProcessBuilder("pm", "install", "-r", "-i", installerPkg, tmp.absolutePath)
                    .redirectErrorStream(true)
                    .start()
            }

            if (size > 0L) {
                ParcelFileDescriptor.AutoCloseInputStream(pfd).use { input ->
                    process.outputStream.use { output ->
                        input.copyTo(output)
                        output.flush()
                    }
                }
            }

            val output = process.inputStream.bufferedReader().use { it.readText().trim() }
            val code = process.waitFor()
            if (code == 0 || output.contains("Success", ignoreCase = true)) {
                "OK"
            } else {
                "ERR:$code:$output"
            }
        } catch (t: Throwable) {
            "ERR:-1:${t.message ?: t.javaClass.simpleName}"
        } finally {
            runCatching { pfd.close() }
            runCatching { tempFile?.delete() }
        }
    }

    companion object {
        const val DESCRIPTOR = "com.aadash.prefs.IShizukuInstaller"
        const val TRANSACTION_INSTALL = FIRST_CALL_TRANSACTION
    }
}
