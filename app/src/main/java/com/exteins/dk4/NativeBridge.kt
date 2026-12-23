package com.exteins.dk4

import android.graphics.Bitmap

object NativeBridge {
    init {
        System.loadLibrary("dk4android")
    }

    external fun nativeLoadGame(gameDir: String): Boolean
    external fun nativeStepFrame(maxInsns: Int): Boolean
    external fun nativeGetFbWidth(): Int
    external fun nativeGetFbHeight(): Int
    external fun nativeBlitToBitmap(bitmap: Bitmap): Boolean
    external fun nativeMouseMove(x: Int, y: Int)
    external fun nativeMouseButton(button: Int, down: Boolean)
    external fun nativeKey(vk: Int, down: Boolean)
    external fun nativeGetFault(): String
}
