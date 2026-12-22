package com.XDurango.VoLlama

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

object AppPermissions {

    /** Necesarios para Nearby y para el micrófono. */
    val nearby: Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE,
                Manifest.permission.RECORD_AUDIO,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ) + if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                // No existe en Android 12: pedirlo ahí hace que la solicitud falle siempre.
                arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)
            } else emptyArray()
        } else {
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.RECORD_AUDIO
            )
        }

    /** Lo que se pide al usuario: lo anterior más las notificaciones (para que suenen las llamadas). */
    val all: Array<String> =
        nearby + if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.POST_NOTIFICATIONS)
        } else emptyArray()

    fun granted(context: Context, permissions: Array<String>): Boolean = permissions.all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }
}
