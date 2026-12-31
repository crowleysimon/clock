package com.crowleysimon.clock.data

import androidx.annotation.StringRes
import com.crowleysimon.clock.R

data class LicenseEntry(
    val groupPrefix: String,
    @StringRes val name: Int,
    val licence: String,
)

/** The licence coverage list; a drift test keeps it honest against the catalog. */
object Licenses {
    val entries = listOf(
        LicenseEntry(
            groupPrefix = "androidx",
            name = R.string.licence_androidx,
            licence = "Apache-2.0",
        ),
        LicenseEntry(
            groupPrefix = "com.google.dagger",
            name = R.string.licence_dagger_hilt,
            licence = "Apache-2.0",
        ),
        LicenseEntry(
            groupPrefix = "com.google.errorprone",
            name = R.string.licence_error_prone,
            licence = "Apache-2.0",
        ),
        LicenseEntry(
            groupPrefix = "io.sentry",
            name = R.string.licence_sentry,
            licence = "MIT",
        ),
        LicenseEntry(
            groupPrefix = "org.rsms.inter",
            name = R.string.licence_inter,
            licence = "SIL OFL 1.1",
        ),
        LicenseEntry(
            groupPrefix = "org.jetbrains.kotlinx",
            name = R.string.licence_kotlin_coroutines,
            licence = "Apache-2.0",
        ),
        LicenseEntry(
            groupPrefix = "org.robolectric",
            name = R.string.licence_robolectric,
            licence = "MIT",
        ),
        LicenseEntry(
            groupPrefix = "junit",
            name = R.string.licence_junit,
            licence = "EPL-1.0",
        ),
    )
}
