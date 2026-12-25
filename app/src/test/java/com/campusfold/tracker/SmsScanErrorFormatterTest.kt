package com.campusfold.tracker

import com.campusfold.tracker.worker.SmsScanWorker
import org.junit.Assert.assertEquals
import org.junit.Test

class SmsScanErrorFormatterTest {

    @Test
    fun permissionDeniedReturnsActionableMessage() {
        assertEquals(
            "READ_SMS permission denied. Grant SMS access in App Settings.",
            SmsScanWorker.formatScanFailureMessage(
                status = "PERMISSION_DENIED",
                errorType = null,
                errorStep = null,
                errorMessage = null
            )
        )
    }

    @Test
    fun cursorNullReturnsClearDeviceMessage() {
        assertEquals(
            "Unable to read SMS inbox on this device.",
            SmsScanWorker.formatScanFailureMessage(
                status = "CURSOR_NULL",
                errorType = null,
                errorStep = "SMS_QUERY",
                errorMessage = null
            )
        )
    }

    @Test
    fun fullErrorDetailsAreNeverMasked() {
        assertEquals(
            "SMS scan failed [SMS_QUERY]: SecurityException — Missing READ_SMS grant",
            SmsScanWorker.formatScanFailureMessage(
                status = "ERROR",
                errorType = "SecurityException",
                errorStep = "SMS_QUERY",
                errorMessage = "Missing READ_SMS grant"
            )
        )
    }

    @Test
    fun typeOnlyAndMessageOnlyFormatCleanly() {
        assertEquals(
            "SMS scan failed [DB_INIT]: NoSuchMethodError",
            SmsScanWorker.formatScanFailureMessage(
                status = null,
                errorType = "NoSuchMethodError",
                errorStep = "DB_INIT",
                errorMessage = null
            )
        )
        assertEquals(
            "SMS scan failed [UNKNOWN]: Disk full",
            SmsScanWorker.formatScanFailureMessage(
                status = null,
                errorType = null,
                errorStep = null,
                errorMessage = "Disk full"
            )
        )
    }

    @Test
    fun statusOnlyAndEmptyFallbacksWork() {
        assertEquals(
            "SMS scan failed: CANCELLED",
            SmsScanWorker.formatScanFailureMessage(
                status = "CANCELLED",
                errorType = null,
                errorStep = null,
                errorMessage = null
            )
        )
        assertEquals(
            "SMS scan failed: Unknown error",
            SmsScanWorker.formatScanFailureMessage(
                status = null,
                errorType = null,
                errorStep = null,
                errorMessage = null
            )
        )
        assertEquals(
            "SMS scan failed: Unknown error",
            SmsScanWorker.formatScanFailureMessage(
                status = "ERROR",
                errorType = " ",
                errorStep = "",
                errorMessage = " "
            )
        )
    }
}
