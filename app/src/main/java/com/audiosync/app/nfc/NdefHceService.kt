package com.audiosync.app.nfc

import android.app.Activity
import android.content.ComponentName
import android.nfc.NfcAdapter
import android.nfc.cardemulation.CardEmulation
import android.nfc.cardemulation.HostApduService
import android.os.Bundle

object ActiveSessionUriHolder {
    @Volatile
    var currentJoinUri: String? = null
}

class NdefHceService : HostApduService() {
    private val processor = Type4NdefApduProcessor { ActiveSessionUriHolder.currentJoinUri }

    override fun processCommandApdu(commandApdu: ByteArray?, extras: Bundle?): ByteArray {
        return processor.processCommand(commandApdu)
    }

    override fun onDeactivated(reason: Int) {
        processor.reset()
    }
}

class HostNfcForegroundController {
    fun setHostPreferred(activity: Activity, enabled: Boolean) {
        val adapter = NfcAdapter.getDefaultAdapter(activity) ?: return
        if (!adapter.isEnabled) return
        val cardEmulation = runCatching { CardEmulation.getInstance(adapter) }.getOrNull() ?: return
        val serviceName = ComponentName(activity, NdefHceService::class.java)
        runCatching {
            if (enabled) {
                cardEmulation.setPreferredService(activity, serviceName)
            } else {
                cardEmulation.unsetPreferredService(activity)
            }
        }
    }
}
