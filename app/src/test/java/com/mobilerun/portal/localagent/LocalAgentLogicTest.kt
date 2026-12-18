package com.mobilerun.portal.localagent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LocalAgentLogicTest {

    // ---- Parseur d'action ----

    @Test fun parseTapIndex() {
        assertEquals(AgentAction.TapIndex(12), AgentActionParser.parse("""{"action":"tap","index":12}"""))
    }

    @Test fun parseTapCoords() {
        assertEquals(
            AgentAction.TapCoords(500, 320),
            AgentActionParser.parse("""{"action":"tap","x":500,"y":320}"""),
        )
    }

    @Test fun parseWithSurroundingText() {
        val raw = "Voici l'action :\n```json\n{\"action\":\"back\"}\n```"
        assertEquals(AgentAction.Back, AgentActionParser.parse(raw))
    }

    @Test fun parseTypeWithEscapes() {
        val a = AgentActionParser.parse("""{"action":"type","text":"l'été \"chaud\""}""")
        assertEquals(AgentAction.TypeText("l'été \"chaud\""), a)
    }

    @Test fun parseDoneAndAsk() {
        assertEquals(
            AgentAction.Done("terminé"),
            AgentActionParser.parse("""{"action":"done","summary":"terminé"}"""),
        )
        assertTrue(AgentActionParser.parse("""{"action":"ask_user","question":"lequel ?"}""")
            is AgentAction.AskUser)
    }

    @Test fun rejectUnknownAction() = expectParseError("""{"action":"rm_rf"}""")
    @Test fun rejectCoordsOutOfRange() = expectParseError("""{"action":"tap","x":1200,"y":10}""")
    @Test fun rejectNegativeIndex() = expectParseError("""{"action":"tap","index":-1}""")
    @Test fun rejectBadDirection() = expectParseError("""{"action":"swipe","direction":"diagonal"}""")
    @Test fun rejectNoJson() = expectParseError("je ne sais pas")
    @Test fun rejectUnclosed() = expectParseError("""{"action":"back"""")

    private fun expectParseError(raw: String) {
        try {
            AgentActionParser.parse(raw)
            fail("devait rejeter: $raw")
        } catch (expected: ActionParseException) {
            // ok
        }
    }

    // ---- Garde-fous ----

    @Test fun sensitiveLabelNeedsConfirm() {
        assertEquals(
            SafetyPolicy.Verdict.CONFIRM,
            SafetyPolicy.evaluate(AgentAction.TapIndex(3), "Envoyer"),
        )
        assertEquals(
            SafetyPolicy.Verdict.CONFIRM,
            SafetyPolicy.evaluate(AgentAction.TapIndex(3), "Payer 42,00 €"),
        )
        assertEquals(
            SafetyPolicy.Verdict.CONFIRM,
            SafetyPolicy.evaluate(AgentAction.TapIndex(3), "Supprimer le compte"),
        )
    }

    @Test fun benignLabelAllowed() {
        assertEquals(
            SafetyPolicy.Verdict.ALLOW,
            SafetyPolicy.evaluate(AgentAction.TapIndex(1), "Wi-Fi"),
        )
        assertEquals(
            SafetyPolicy.Verdict.ALLOW,
            SafetyPolicy.evaluate(AgentAction.Back, null),
        )
    }

    @Test fun secretTypingRefused() {
        assertEquals(
            SafetyPolicy.Verdict.REFUSE,
            SafetyPolicy.evaluate(AgentAction.TypeText("hunter2"), "Mot de passe", true),
        )
        assertEquals(
            SafetyPolicy.Verdict.REFUSE,
            SafetyPolicy.evaluate(AgentAction.TypeText("123456"), "Code"),
        )
        assertEquals(
            SafetyPolicy.Verdict.REFUSE,
            SafetyPolicy.evaluate(AgentAction.TypeText("4111 1111 1111 1111"), "Carte"),
        )
    }

    @Test fun normalTypingAllowed() {
        assertEquals(
            SafetyPolicy.Verdict.ALLOW,
            SafetyPolicy.evaluate(AgentAction.TypeText("rendez-vous à 18h30"), "Message"),
        )
    }

    // ---- Choix du modèle ----

    @Test fun modelByRam() {
        assertEquals(
            ModelAdvisor.Recommendation.VL_4B_Q4,
            ModelAdvisor.recommend(8_000_000_000L),
        )
        assertEquals(
            ModelAdvisor.Recommendation.VL_2B_Q4,
            ModelAdvisor.recommend(6_000_000_000L),
        )
        assertEquals(
            ModelAdvisor.Recommendation.TOO_LITTLE_RAM,
            ModelAdvisor.recommend(4_000_000_000L),
        )
    }

    @Test fun fitsInRam() {
        // 4B Q4_K_M 2,5 Go + mmproj 0,45 Go sur 8 Go : ok. Sur 6 Go : non.
        assertTrue(ModelAdvisor.fitsInRam(2_500_000_000L, 450_000_000L, 8_000_000_000L))
        assertFalse(ModelAdvisor.fitsInRam(2_500_000_000L, 450_000_000L, 6_000_000_000L))
    }
}
