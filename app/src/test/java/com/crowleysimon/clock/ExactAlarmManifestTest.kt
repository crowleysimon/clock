package com.crowleysimon.clock

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A fresh install must arm exact alarms without the user first visiting the
 * system grant page: `USE_EXACT_ALARM` is install-granted for alarm/timer
 * apps, unlike `SCHEDULE_EXACT_ALARM`, which Android 14 denies by default.
 *
 * Reads the merged manifest through the platform's `PackageInfo`, so this
 * pins what the built app actually requests rather than the source XML.
 */
@RunWith(RobolectricTestRunner::class)
class ExactAlarmManifestTest {
    @Test
    fun `the merged manifest requests the install-granted exact alarm permission`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val requestedPermissions = context.packageManager
            .getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions
            ?.toList()
            .orEmpty()

        assertTrue(
            "USE_EXACT_ALARM is granted at install; requested: $requestedPermissions",
            requestedPermissions.contains(Manifest.permission.USE_EXACT_ALARM),
        )
        assertFalse(
            "SCHEDULE_EXACT_ALARM is default-denied on Android 14+; requested: $requestedPermissions",
            requestedPermissions.contains(Manifest.permission.SCHEDULE_EXACT_ALARM),
        )
    }
}
