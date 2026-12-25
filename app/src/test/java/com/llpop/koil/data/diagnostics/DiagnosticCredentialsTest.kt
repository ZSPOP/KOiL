package com.llpop.koil.data.diagnostics

import com.llpop.koil.data.diagnostics.DiagnosticReport.CredentialState
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The credential rules, case by case.
 *
 * These are the cases a "set / not set" boolean got wrong: a slot the user emptied was reported as filled, and a fresh
 * install was reported as empty while the built-in default was in force. Both read backwards to whoever is debugging
 * a sync failure, so each case is pinned here rather than checked by eye in a report on a phone.
 */
class DiagnosticCredentialsTest {

    private val defaultUrl = "https://dav.example.com/dav/koil_backup.json"
    private val defaultEiaKey = "BUILT-IN-KEY"

    @Test
    fun `url compares against the default`() {
        assertEquals(CredentialState.BuiltIn, DiagnosticCredentials.url(defaultUrl, defaultUrl))
        assertEquals(CredentialState.Custom, DiagnosticCredentials.url("https://my.dav/x.json", defaultUrl))
    }

    @Test
    fun `never-set account falls back to the built-in one`() {
        // A fresh install: nothing stored, marker false, so the built-in account is in force
        assertEquals(CredentialState.BuiltIn, DiagnosticCredentials.account("", everSet = false, isBuiltIn = false))
    }

    @Test
    fun `cleared account is reported as cleared, not as filled`() {
        // The user emptied the box after filling it: blank storage, marker true, and nothing is in force
        assertEquals(CredentialState.Cleared, DiagnosticCredentials.account("", everSet = true, isBuiltIn = false))
    }

    @Test
    fun `account holding the built-in value reads as built-in rather than custom`() {
        assertEquals(CredentialState.BuiltIn, DiagnosticCredentials.account("kay", everSet = true, isBuiltIn = true))
    }

    @Test
    fun `account holding a value of the user's own reads as custom`() {
        assertEquals(
            CredentialState.Custom,
            DiagnosticCredentials.account("someone@example.com", everSet = true, isBuiltIn = false),
        )
    }

    @Test
    fun `never-set password falls back to the built-in one`() {
        assertEquals(CredentialState.BuiltIn, DiagnosticCredentials.password("", everSet = false))
    }

    @Test
    fun `cleared password is reported as cleared`() {
        assertEquals(CredentialState.Cleared, DiagnosticCredentials.password("", everSet = true))
    }

    @Test
    fun `any stored password counts as custom, ciphertext included`() {
        // The report never decrypts, so a stored blob is all it can see
        assertEquals(CredentialState.Custom, DiagnosticCredentials.password("enc:v1:abcdef", everSet = true))
    }

    @Test
    fun `emptied EIA key is reported as cleared, not as custom`() {
        // "" != default, which is why a bare inequality check called a cleared key custom
        assertEquals(CredentialState.Cleared, DiagnosticCredentials.eiaKey("", defaultEiaKey))
    }

    @Test
    fun `EIA key equal to the built-in one reads as built-in`() {
        assertEquals(CredentialState.BuiltIn, DiagnosticCredentials.eiaKey(defaultEiaKey, defaultEiaKey))
    }

    @Test
    fun `EIA key of the user's own reads as custom`() {
        assertEquals(CredentialState.Custom, DiagnosticCredentials.eiaKey("USER-KEY", defaultEiaKey))
    }
}
