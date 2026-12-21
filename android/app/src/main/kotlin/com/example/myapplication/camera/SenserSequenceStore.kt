/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.example.myapplication.camera

import java.lang.ref.WeakReference

/**
 * Tracks the shared Senser packet sequence counter across M2 and M3 operations
 * sharing the same UsbDeviceConnection instance, without retaining a strong reference.
 *
 * Uses object identity (===) so reused Linux file descriptors or newly opened
 * connections automatically restart at sequence 1.
 */
class SenserSequenceStore {
    private val lock = Any()
    private var handleRef: WeakReference<Any>? = null
    private var nextSequence: Int = 1

    fun get(connectionHandle: Any?): Int = synchronized(lock) {
        if (connectionHandle == null) return 1
        val stored = handleRef?.get()
        if (stored === connectionHandle) nextSequence else 1
    }

    fun save(connectionHandle: Any?, sequence: Int) = synchronized(lock) {
        if (connectionHandle == null) return
        val stored = handleRef?.get()
        if (stored !== connectionHandle) {
            handleRef = WeakReference(connectionHandle)
        }
        nextSequence = sequence and 0xFFFF
    }

    fun reset() = synchronized(lock) {
        handleRef = null
        nextSequence = 1
    }
}