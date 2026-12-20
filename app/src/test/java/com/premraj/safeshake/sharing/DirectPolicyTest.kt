package com.premraj.safeshake.sharing

import org.junit.Assert.*
import org.junit.Test

class DirectPolicyTest {
    private val endpoint = "https://alerts.example"
    private val token = "Ab9_-".repeat(8) + "abc"
    private fun id(index: Int) = "00000000-0000-4000-8000-${index.toString().padStart(12, '0')}"

    @Test fun ownerAndContactIdsRequireCanonicalLowercaseUuids() {
        assertTrue(DirectPolicy.validId("12345678-90ab-4cde-8123-456789abcdef"))
        listOf("1-2-3-4-5", "12345678-90AB-4cde-8123-456789abcdef", "../owners", id(1) + "?x=1")
            .forEach { assertFalse(DirectPolicy.validId(it)) }
    }

    @Test fun secretsAndInviteFragmentsUseExactlyTheExpectedUrlSafeFormat() {
        assertTrue(DirectPolicy.validSecret(token))
        listOf(token.drop(1), token + "a", "a".repeat(42) + "+", "a".repeat(42) + "=", "a".repeat(42) + "\n")
            .forEach { assertFalse(DirectPolicy.validSecret(it)) }
    }

    @Test fun equivalentHttpsOriginsReuseOneCredentialDestination() {
        assertEquals(endpoint, DirectPolicy.endpoint(" https://ALERTS.example:443/ ", debug = false))
        assertEquals("https://alerts.example:8443", DirectPolicy.endpoint("https://alerts.example:8443", debug = false))
        listOf("https://user@alerts.example", "$endpoint/path", "$endpoint?key=value", "$endpoint#other", "http://alerts.example")
            .forEach { assertNull(DirectPolicy.endpoint(it, debug = false)) }
        assertNull(DirectPolicy.endpoint("http://localhost:8787", debug = false))
        assertEquals("http://localhost:8787", DirectPolicy.endpoint("http://localhost:8787", debug = true))
    }

    @Test fun invitationsMustStayOnTheConfiguredServerAndExactRoute() {
        val expected = "$endpoint/direct#invite=$token"
        assertEquals(expected, DirectPolicy.inviteUrl(endpoint, expected, debug = false))
        assertEquals(expected, DirectPolicy.inviteUrl(endpoint, "https://ALERTS.example:443/direct#invite=$token", debug = false))
        listOf("https://other.example/direct#invite=$token", "http://alerts.example/direct#invite=$token",
            "https://alerts.example:8443/direct#invite=$token", "$endpoint/track#invite=$token",
            "$endpoint/direct/../other#invite=$token", "$endpoint/%64irect#invite=$token",
            "$endpoint/direct?redirect=other#invite=$token", "$endpoint/direct#invite=$token&next=other",
            "$endpoint/direct#invite=%41${token.drop(1)}", "https://alerts.example@other.example/direct#invite=$token")
            .forEach { assertNull(it, DirectPolicy.inviteUrl(endpoint, it, debug = false)) }
    }

    @Test fun debugInvitationsCannotEscapeTheChosenLoopbackOrigin() {
        val local = "http://localhost:8787"
        assertEquals("$local/direct#invite=$token", DirectPolicy.inviteUrl(local, "$local/direct#invite=$token", debug = true))
        assertNull(DirectPolicy.inviteUrl(local, "http://127.0.0.1:8787/direct#invite=$token", debug = true))
        assertNull(DirectPolicy.inviteUrl(local, "http://localhost:8788/direct#invite=$token", debug = true))
    }

    @Test fun removedAndLocallyRevokingContactsCannotBeSentAnAlert() {
        val selected = DirectPolicy.recipients(listOf(id(1), id(1), id(2), id(3), "invalid"),
            current = listOf(id(1), id(2)), revoking = listOf(id(2)))
        assertEquals(listOf(id(1)), selected)
        assertTrue(DirectPolicy.recipients(listOf(id(1)), emptyList()).isEmpty())
    }

    @Test fun recipientSelectionIsDeduplicatedAndBoundedToFive() {
        val all = (1..8).map(::id)
        assertEquals(all.take(5), DirectPolicy.recipients(all + all, all))
    }

    @Test fun unpairedContactsAreCountedSeparatelyFromUnknownAttempts() {
        val summary = DirectPolicy.resultSummary(listOf(DirectAttemptStatus("accepted"), DirectAttemptStatus("not_paired")))
        assertTrue(summary.contains("1 provider-accepted"))
        assertTrue(summary.contains("1 skipped for missing pairing"))
        assertTrue(summary.contains("0 unconfirmed"))
    }

    @Test fun priorAcceptanceIsReportedWithoutClaimingRecipientDelivery() {
        val summary = DirectPolicy.resultSummary(listOf(DirectAttemptStatus("accepted"),
            DirectAttemptStatus("already_attempted", "accepted"), DirectAttemptStatus("failed"),
            DirectAttemptStatus("unknown"), DirectAttemptStatus("already_attempted", "pending")))
        assertTrue(summary.contains("2 provider-accepted"))
        assertTrue(summary.contains("1 failed"))
        assertTrue(summary.contains("2 unconfirmed"))
        assertTrue(summary.contains("Acceptance is not confirmed recipient delivery"))
    }
}
