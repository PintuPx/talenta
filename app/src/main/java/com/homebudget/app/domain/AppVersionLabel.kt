package com.homebudget.app.domain

/** How the app version is written, so the build number is never shown as a bare "(9)". */
object AppVersionLabel {
    /** "0.5.0 · build 9" */
    fun short(versionName: String, versionCode: Long): String = "$versionName · build $versionCode"

    /** What TalkBack reads: "Version 0.5.0, build 9" */
    fun spoken(versionName: String, versionCode: Long): String = "Version $versionName, build $versionCode"
}
