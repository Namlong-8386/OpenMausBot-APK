package com.openmausbot.android.ui

object AnsiStripper {
    private val ANSI_CSI = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]")
    private val ANSI_OSC = Regex("\u001B\\].*?(\u0007|\u001B\\\\)")

    fun clean(raw: String): String {
        return raw
            .replace(ANSI_OSC, "")
            .replace(ANSI_CSI, "")
            .replace("\r\n", "\n")
            .replace("\r", "")
    }
}
