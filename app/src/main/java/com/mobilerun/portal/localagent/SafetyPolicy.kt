package com.mobilerun.portal.localagent

import java.text.Normalizer

/**
 * Garde-fous de l'agent local. Deux niveaux :
 *  - REFUS sec : saisie de secrets (mot de passe, code, paiement, longues
 *    suites de chiffres) — jamais exécutée, même avec confirmation.
 *  - CONFIRMATION : action dont le libellé de l'élément visé évoque un
 *    envoi, un paiement, un achat, une suppression, une validation…
 *    L'utilisatrice doit valider explicitement avant exécution.
 */
object SafetyPolicy {

    enum class Verdict { ALLOW, CONFIRM, REFUSE }

    private val sensitiveWords = listOf(
        "envoyer", "send", "payer", "pay", "acheter", "buy", "commander",
        "supprimer", "delete", "effacer", "confirmer", "confirm", "valider",
        "transferer", "virement", "publier", "publish", "partager", "share",
        "s abonner", "subscribe", "reserver", "book", "installer", "install",
        "desinstaller", "uninstall", "autoriser", "allow", "accepter",
    )

    private val secretWords = listOf(
        "mot de passe", "password", "code pin", "code de verification",
        "code recu", "otp", "cvv", "cvc", "numero de carte", "card number",
        "iban", "identifiant bancaire",
    )

    /** Normalise : minuscules, sans accents, apostrophes/tirets -> espaces. */
    fun normalize(text: String): String {
        val noAccent = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
        return noAccent.replace(Regex("[^a-z0-9]+"), " ").trim()
    }

    private fun containsWord(normalized: String, words: List<String>): Boolean {
        val padded = " $normalized "
        return words.any { padded.contains(" ${normalize(it)} ") }
    }

    /**
     * @param action action demandée par le modèle
     * @param targetLabel libellé de l'élément visé (texte/description), si connu
     * @param targetIsPasswordField vrai si le champ ciblé est un champ mot de passe
     */
    fun evaluate(
        action: AgentAction,
        targetLabel: String?,
        targetIsPasswordField: Boolean = false,
    ): Verdict {
        if (action is AgentAction.TypeText) {
            if (targetIsPasswordField) return Verdict.REFUSE
            if (looksLikeSecret(action.text)) return Verdict.REFUSE
            val label = targetLabel?.let { normalize(it) }
            if (label != null && containsWord(label, secretWords)) return Verdict.REFUSE
        }
        val label = targetLabel?.let { normalize(it) } ?: return Verdict.ALLOW
        if (containsWord(label, secretWords) &&
            (action is AgentAction.TapIndex || action is AgentAction.TapCoords)
        ) {
            // Toucher un champ sensible est permis (focus), y saisir ne l'est pas.
            return Verdict.ALLOW
        }
        return if (containsWord(label, sensitiveWords)) Verdict.CONFIRM else Verdict.ALLOW
    }

    /** Détecte codes, numéros de carte et longues suites de chiffres. */
    fun looksLikeSecret(text: String): Boolean {
        val digits = text.filter { it.isDigit() }
        // 12+ chiffres (carte, IBAN, téléphone long…) ou suite de 6+ chiffres
        // isolée type code de vérification.
        if (digits.length >= 12) return true
        if (Regex("(?<!\\d)\\d{6,}(?!\\d)").containsMatchIn(text)) return true
        // Format carte 4x4
        if (Regex("\\d{4}[\\s-]\\d{4}[\\s-]\\d{4}").containsMatchIn(text)) return true
        return false
    }
}
