package com.aadash.prefs

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import com.aadash.stats.BuildConfig
import rikka.shizuku.Shizuku
import timber.log.Timber
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Обёртка над Shizuku UserService для установки APK с источником com.android.vending.
 */
object ShizukuInstaller {

    private val io = Executors.newSingleThreadExecutor()

    fun isAvailable(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun hasPermission(): Boolean = isAvailable() &&
        runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }
            .getOrDefault(false)

    fun requestPermission(requestCode: Int, onResult: (Boolean) -> Unit) {
        if (!isAvailable()) {
            onResult(false)
            return
        }
        if (hasPermission()) {
            onResult(true)
            return
        }
        val listener = object : Shizuku.OnRequestPermissionResultListener {
            override fun onRequestPermissionResult(code: Int, grantResult: Int) {
                if (code != requestCode) return
                Shizuku.removeRequestPermissionResultListener(this)
                onResult(grantResult == PackageManager.PERMISSION_GRANTED)
            }
        }
        Shizuku.addRequestPermissionResultListener(listener)
        runCatching { Shizuku.requestPermission(requestCode) }.onFailure {
            Shizuku.removeRequestPermissionResultListener(listener)
            onResult(false)
        }
    }

    fun install(
        context: Context,
        uri: Uri,
        installerPkg: String = "com.android.vending",
        onDone: (ok: Boolean, detail: String?) -> Unit
    ) {
        val appCtx = context.applicationContext
        val afd = runCatching { appCtx.contentResolver.openAssetFileDescriptor(uri, "r") }.getOrNull()
        val pfd: ParcelFileDescriptor = afd?.parcelFileDescriptor
            ?: runCatching { appCtx.contentResolver.openFileDescriptor(uri, "r") }.getOrNull()
            ?: run {
                onDone(false, "Cannot open APK URI")
                return
            }
        val size = (afd?.length ?: -1L).let { len ->
            if (len > 0L) len else pfd.statSize
        }

        val args = Shizuku.UserServiceArgs(
            ComponentName(appCtx.packageName, ShizukuUserInstallerService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("installer")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)

        val finished = AtomicBoolean(false)
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                if (service == null || !service.pingBinder()) {
                    if (finished.compareAndSet(false, true)) {
                        runCatching { pfd.close() }
                        onDone(false, "Shizuku service binder unavailable")
                    }
                    return
                }
                val selfConn = this
                io.execute {
                    val data = Parcel.obtain()
                    val reply = Parcel.obtain()
                    val result = try {
                        data.writeInterfaceToken(ShizukuUserInstallerService.DESCRIPTOR)
                        pfd.writeToParcel(data, 0)
                        data.writeLong(size)
                        data.writeString(installerPkg)
                        service.transact(ShizukuUserInstallerService.TRANSACTION_INSTALL, data, reply, 0)
                        reply.readException()
                        reply.readString() ?: "ERR:-1:empty reply"
                    } catch (t: Throwable) {
                        Timber.e(t, "Shizuku installFromFd failed")
                        "ERR:-1:${t.message ?: t.javaClass.simpleName}"
                    } finally {
                        data.recycle()
                        reply.recycle()
                        runCatching { pfd.close() }
                        runCatching { Shizuku.unbindUserService(args, selfConn, true) }
                    }
                    if (finished.compareAndSet(false, true)) {
                        onDone(result == "OK", result)
                    }
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                if (finished.compareAndSet(false, true)) {
                    runCatching { pfd.close() }
                    onDone(false, "Shizuku service disconnected")
                }
            }
        }

        runCatching {
            Shizuku.bindUserService(args, conn)
        }.onFailure { t ->
            Timber.e(t, "Shizuku bindUserService failed")
            if (finished.compareAndSet(false, true)) {
                runCatching { pfd.close() }
                onDone(false, t.message)
            }
        }
    }
}
