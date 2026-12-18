package com.mobilerun.portal.localagent

import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Boucle agent 100 % locale, pensée pour un Redmi Note 14 :
 *  1. arbre d'accessibilité compact et numéroté d'abord (texte, peu coûteux) ;
 *  2. capture d'écran réduite seulement si l'arbre est pauvre ou si le
 *     modèle la demande explicitement ({"action":"screenshot"}) ;
 *  3. une seule action JSON par étape, parsée et validée strictement ;
 *  4. confirmation utilisatrice avant toute action sensible ;
 *  5. arrêt immédiat, limite d'étapes, journal sans texte saisi.
 *
 * Les interfaces ci-dessous branchent la boucle sur les mécanismes existants
 * de Portal (arbre, gestes, clavier, capture) sans les dupliquer. Le
 * branchement concret sur ActionDispatcher/ApiHandler reste à faire lors de
 * la première compilation (voir FIONA_LOCAL.md, section « Reste à faire »).
 */
class AgentLoop(
    private val screen: ScreenProvider,
    private val executor: ActionExecutor,
    private val confirmer: Confirmer,
    private val generate: (prompt: String, imagePath: String?) -> String?,
    private val maxSteps: Int = 30,
    private val log: (String) -> Unit = {},
) {
    interface ScreenProvider {
        /** Arbre compact numéroté + libellés par index. */
        fun snapshot(): Snapshot
        /** Capture réduite (max 720p JPEG) ou null si impossible. */
        fun screenshotJpeg(): File?
    }

    data class Snapshot(
        val packageName: String?,
        /** Texte compact : une ligne par élément, "[index] libellé (type)". */
        val treeText: String,
        val labelsByIndex: Map<Int, String>,
        val passwordIndexes: Set<Int> = emptySet(),
    ) {
        /** Arbre jugé pauvre : peu d'éléments décrits -> la vision aidera. */
        val isPoor: Boolean get() = labelsByIndex.size < 4
    }

    interface ActionExecutor {
        /** Exécute l'action validée. Retourne false si échec. */
        fun execute(action: AgentAction): Boolean
    }

    interface Confirmer {
        /** Bloquant, thread d'arrière-plan. True = l'utilisatrice accepte. */
        fun confirm(description: String): Boolean
    }

    private val stopRequested = AtomicBoolean(false)

    fun stop() {
        stopRequested.set(true)
        LlamaCppBridge.cancel()
    }

    sealed class Result {
        data class Done(val summary: String, val steps: Int) : Result()
        data class Stopped(val steps: Int) : Result()
        data class Failed(val reason: String, val steps: Int) : Result()
        data class NeedsUser(val question: String, val steps: Int) : Result()
    }

    /** Bloquant : appeler depuis un thread d'arrière-plan. */
    fun run(goalFr: String): Result {
        stopRequested.set(false)
        val history = mutableListOf<String>()
        var forceScreenshot = false

        for (step in 1..maxSteps) {
            if (stopRequested.get()) return Result.Stopped(step - 1)
            val snap = screen.snapshot()
            val useImage = forceScreenshot || snap.isPoor
            forceScreenshot = false
            val image = if (useImage) screen.screenshotJpeg() else null

            val prompt = buildPrompt(goalFr, snap, history, image != null)
            val raw = generate(prompt, image?.absolutePath)
                ?: return Result.Failed("Le modèle n'a pas répondu (annulé ou erreur).", step)

            val action = try {
                AgentActionParser.parse(raw)
            } catch (e: ActionParseException) {
                history += "Étape $step : réponse illisible (${e.message}), redemande en JSON strict."
                log("Étape $step : JSON invalide, nouvelle tentative")
                continue
            }

            when (action) {
                is AgentAction.Done -> return Result.Done(action.summary, step)
                is AgentAction.AskUser -> return Result.NeedsUser(action.question, step)
                is AgentAction.RequestScreenshot -> {
                    forceScreenshot = true
                    history += "Étape $step : capture d'écran demandée."
                    continue
                }
                else -> Unit
            }

            // Validation contre l'écran réel.
            val label: String?
            val isPassword: Boolean
            when (action) {
                is AgentAction.TapIndex -> {
                    label = snap.labelsByIndex[action.index]
                        ?: run {
                            history += "Étape $step : index ${action.index} inexistant."
                            continue
                        }
                    isPassword = action.index in snap.passwordIndexes
                }
                is AgentAction.TypeText -> {
                    label = null
                    isPassword = snap.passwordIndexes.isNotEmpty()
                }
                else -> { label = null; isPassword = false }
            }

            when (SafetyPolicy.evaluate(action, label, isPassword)) {
                SafetyPolicy.Verdict.REFUSE -> {
                    history += "Étape $step : action refusée par les garde-fous (secret)."
                    log("Étape $step : refus garde-fous")
                    continue
                }
                SafetyPolicy.Verdict.CONFIRM -> {
                    val desc = describe(action, label)
                    if (!confirmer.confirm(desc)) {
                        return Result.NeedsUser("Action refusée par l'utilisatrice : $desc", step)
                    }
                }
                SafetyPolicy.Verdict.ALLOW -> Unit
            }

            if (stopRequested.get()) return Result.Stopped(step - 1)
            val ok = executor.execute(action)
            // Journal : jamais le texte saisi.
            val entry = "Étape $step : ${describe(action, label)} -> ${if (ok) "ok" else "échec"}"
            history += entry
            log(entry)
            if (action is AgentAction.Wait) {
                try { Thread.sleep(action.millis) } catch (e: InterruptedException) {
                    return Result.Stopped(step)
                }
            }
        }
        return Result.Failed("Limite de $maxSteps étapes atteinte.", maxSteps)
    }

    private fun describe(action: AgentAction, label: String?): String = when (action) {
        is AgentAction.TapIndex -> "toucher [${action.index}] ${label ?: ""}".trim()
        is AgentAction.TapCoords -> "toucher (${action.x1000},${action.y1000})"
        is AgentAction.TypeText -> "saisir du texte (${action.text.length} caractères)"
        is AgentAction.Swipe -> "défiler ${action.direction}"
        is AgentAction.Back -> "retour"
        is AgentAction.Home -> "accueil"
        is AgentAction.OpenApp -> "ouvrir ${action.name}"
        is AgentAction.Wait -> "attendre ${action.millis} ms"
        is AgentAction.AskUser -> "question à l'utilisatrice"
        is AgentAction.Done -> "terminé"
        is AgentAction.RequestScreenshot -> "capture d'écran"
    }

    private fun buildPrompt(
        goalFr: String,
        snap: Snapshot,
        history: List<String>,
        hasImage: Boolean,
    ): String = buildString {
        appendLine(SYSTEM_PROMPT_FR)
        appendLine()
        appendLine("Objectif : $goalFr")
        appendLine("Application au premier plan : ${snap.packageName ?: "inconnue"}")
        if (hasImage) appendLine("Une capture d'écran réduite est jointe.")
        appendLine("Éléments de l'écran :")
        appendLine(snap.treeText.ifBlank { "(arbre vide)" })
        if (history.isNotEmpty()) {
            appendLine("Historique :")
            history.takeLast(12).forEach { appendLine("- $it") }
        }
        appendLine("Réponds par UN seul objet JSON d'action, sans autre texte.")
    }

    companion object {
        const val SYSTEM_PROMPT_FR: String = """
Tu es Fiona, agent local qui contrôle un téléphone Android pour Zaïna.
À chaque étape, choisis UNE action et réponds uniquement par un objet JSON :
{"action":"tap","index":N} toucher l'élément numéroté N
{"action":"tap","x":0-1000,"y":0-1000} toucher des coordonnées (seulement avec capture)
{"action":"type","text":"..."} saisir du texte dans le champ focalisé
{"action":"swipe","direction":"up|down|left|right"}
{"action":"back"} {"action":"home"}
{"action":"open_app","name":"Nom de l'app"}
{"action":"wait","millis":1000}
{"action":"screenshot"} si l'arbre ne suffit pas pour décider
{"action":"ask_user","question":"..."} si tu es bloqué ou incertain
{"action":"done","summary":"..."} quand l'objectif est atteint
Règles : préfère toujours l'index numéroté aux coordonnées. Ne saisis jamais
de mot de passe, code ou information de paiement. En cas de doute, ask_user.
"""
    }
}
