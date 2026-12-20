package com.enzohenr.bridge.ui

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DeviceEvidenceTest {
    private fun entry(kind: String, op: String, code: String, data: JSONObject) =
        JSONObject().put("tipo", kind).put("op", op).put("code", code).put("data", data.toString())

    @Test fun distinguishesDispatcherSuccessFromDeviceAcceptance() {
        val sent = entry("interactuar", "write", "OK", JSONObject().put("rx", "(sin datos)"))
        val denied = entry("interactuar", "http", "OK", JSONObject().put("status", 403))
        val accepted = entry("interactuar", "write", "OK", JSONObject().put("rx", "+0,02s RX 3: 4F 4B 0D | OK."))
        assertTrue(DeviceEvidence.summarize(listOf(sent, denied)).isEmpty())
        assertEquals("Orden aceptada", DeviceEvidence.summarize(listOf(accepted)).single().state)
    }

    @Test fun summarizesSuccessfulReadsWithoutCopyingRawDeviceData() {
        val denied = entry("escuchar", "get", "OK", JSONObject().put("status", 403))
        val result = entry("escuchar", "get", "OK", JSONObject().put("status", 200).put("cuerpo", "contenido privado"))
        assertTrue(DeviceEvidence.summarize(listOf(denied)).isEmpty())
        assertEquals(listOf(DeviceEvidence.Finding("Consulta", "Consultado")), DeviceEvidence.summarize(listOf(result)))
    }
}
