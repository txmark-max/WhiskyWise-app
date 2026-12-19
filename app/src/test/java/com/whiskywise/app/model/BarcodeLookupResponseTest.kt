package com.whiskywise.app.model

import com.google.gson.Gson
import org.junit.Assert.*
import org.junit.Test

class BarcodeLookupResponseTest {
    private val gson = Gson()

    @Test fun catalogMatchHasSeparateFlagAndMetadata() {
        val json = """{"found":false,"external_found":true,"source":"iowa_spirits_catalog","product":{"name":"Weller Reserve 7YR Bourbon","distillery":null,"abv":45.0,"barcode":"088004025748","quantity":"750 mL","source":"iowa_spirits_catalog"}}"""
        val response = gson.fromJson(json, BarcodeLookupResponse::class.java)
        assertFalse(response.found)
        assertTrue(response.externalFound)
        assertNull(response.id)
        assertEquals("Weller Reserve 7YR Bourbon", response.product?.name)
        assertEquals(45.0, response.product?.abv ?: 0.0, 0.001)
        assertEquals("088004025748", response.product?.barcode)
    }

    @Test fun existingCollectionRecordDoesNotBecomeSuggestion() {
        val response = gson.fromJson("""{"found":true,"id":42,"name":"My Bottle"}""", BarcodeLookupResponse::class.java)
        assertTrue(response.found)
        assertEquals(42, response.id)
        assertNull(response.product)
    }

    @Test fun missingBarcodeStillAllowsManualEntry() {
        val response = gson.fromJson("""{"found":false,"external_found":false}""", BarcodeLookupResponse::class.java)
        assertFalse(response.found)
        assertFalse(response.externalFound)
        assertNull(response.product)
    }
}
