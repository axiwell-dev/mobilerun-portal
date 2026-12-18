package com.mobilerun.portal.localagent

/**
 * Actions que le modèle local peut demander. Le modèle ne produit jamais de
 * coordonnées libres sans validation : soit un index d'élément numéroté de
 * l'arbre d'accessibilité, soit des coordonnées normalisées 0..1000 vérifiées.
 */
sealed class AgentAction {
    data class TapIndex(val index: Int) : AgentAction()
    data class TapCoords(val x1000: Int, val y1000: Int) : AgentAction()
    data class TypeText(val text: String) : AgentAction()
    data class Swipe(val direction: String) : AgentAction() // up|down|left|right
    object Back : AgentAction()
    object Home : AgentAction()
    data class OpenApp(val name: String) : AgentAction()
    data class Wait(val millis: Long) : AgentAction()
    data class AskUser(val question: String) : AgentAction()
    data class Done(val summary: String) : AgentAction()
    /** Le modèle demande une capture d'écran (arbre insuffisant). */
    object RequestScreenshot : AgentAction()
}

class ActionParseException(message: String) : Exception(message)

/**
 * Parseur strict du JSON d'action produit par le modèle.
 * Format attendu, un seul objet plat, par exemple :
 * {"action":"tap","index":12}
 * {"action":"tap","x":500,"y":320}
 * {"action":"type","text":"bonjour"}
 * {"action":"swipe","direction":"up"}
 * {"action":"back"} {"action":"home"} {"action":"screenshot"}
 * {"action":"open_app","name":"Paramètres"}
 * {"action":"wait","millis":1000}
 * {"action":"ask_user","question":"..."}
 * {"action":"done","summary":"..."}
 *
 * Volontairement sans dépendance Android/org.json pour rester testable en
 * unitaire pur. Tout ce qui n'est pas exactement ce format est rejeté.
 */
object AgentActionParser {

    fun parse(raw: String): AgentAction {
        val fields = FlatJson.parseObject(extractObject(raw))
        val action = fields.string("action")
            ?: throw ActionParseException("champ 'action' manquant")
        return when (action) {
            "tap" -> {
                val index = fields.int("index")
                if (index != null) {
                    if (index < 0) throw ActionParseException("index négatif")
                    AgentAction.TapIndex(index)
                } else {
                    val x = fields.int("x") ?: throw ActionParseException("tap sans index ni x")
                    val y = fields.int("y") ?: throw ActionParseException("tap sans y")
                    if (x !in 0..1000 || y !in 0..1000) {
                        throw ActionParseException("coordonnées hors 0..1000")
                    }
                    AgentAction.TapCoords(x, y)
                }
            }
            "type" -> {
                val text = fields.string("text")
                    ?: throw ActionParseException("type sans texte")
                if (text.isEmpty() || text.length > 2000) {
                    throw ActionParseException("texte vide ou trop long")
                }
                AgentAction.TypeText(text)
            }
            "swipe" -> {
                val dir = fields.string("direction")
                    ?: throw ActionParseException("swipe sans direction")
                if (dir !in setOf("up", "down", "left", "right")) {
                    throw ActionParseException("direction inconnue: $dir")
                }
                AgentAction.Swipe(dir)
            }
            "back" -> AgentAction.Back
            "home" -> AgentAction.Home
            "screenshot" -> AgentAction.RequestScreenshot
            "open_app" -> {
                val name = fields.string("name")?.takeIf { it.isNotBlank() }
                    ?: throw ActionParseException("open_app sans nom")
                AgentAction.OpenApp(name)
            }
            "wait" -> {
                val ms = fields.int("millis")?.toLong() ?: 1000L
                AgentAction.Wait(ms.coerceIn(0L, 10_000L))
            }
            "ask_user" -> AgentAction.AskUser(
                fields.string("question") ?: throw ActionParseException("ask_user sans question")
            )
            "done" -> AgentAction.Done(fields.string("summary") ?: "")
            else -> throw ActionParseException("action inconnue: $action")
        }
    }

    /** Extrait le premier objet {...} équilibré, tolère le texte autour (```json etc.). */
    private fun extractObject(raw: String): String {
        val start = raw.indexOf('{')
        if (start < 0) throw ActionParseException("aucun objet JSON")
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until raw.length) {
            val c = raw[i]
            if (inString) {
                if (escaped) escaped = false
                else if (c == '\\') escaped = true
                else if (c == '"') inString = false
            } else {
                when (c) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return raw.substring(start, i + 1)
                    }
                }
            }
        }
        throw ActionParseException("objet JSON non fermé")
    }
}

/** Mini-parseur JSON pour objets plats (chaînes, nombres, booléens, null). */
internal object FlatJson {

    class Fields(private val map: Map<String, Any?>) {
        fun string(key: String): String? = map[key] as? String
        fun int(key: String): Int? = (map[key] as? Number)?.toInt()
    }

    fun parseObject(s: String): Fields {
        var pos = 0
        fun fail(msg: String): Nothing = throw ActionParseException("JSON invalide: $msg")
        fun skipWs() { while (pos < s.length && s[pos].isWhitespace()) pos++ }
        fun expect(c: Char) {
            skipWs()
            if (pos >= s.length || s[pos] != c) fail("attendu '$c' à $pos")
            pos++
        }
        fun parseString(): String {
            expect('"')
            val sb = StringBuilder()
            while (pos < s.length) {
                val c = s[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= s.length) fail("échappement tronqué")
                        when (val e = s[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'n' -> sb.append('\n')
                            't' -> sb.append('\t')
                            'r' -> sb.append('\r')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('')
                            'u' -> {
                                if (pos + 4 > s.length) fail("\\u tronqué")
                                val hex = s.substring(pos, pos + 4)
                                pos += 4
                                sb.append(hex.toIntOrNull(16)?.toChar() ?: fail("\\u invalide"))
                            }
                            else -> fail("échappement inconnu \\$e")
                        }
                    }
                    else -> sb.append(c)
                }
            }
            fail("chaîne non fermée")
        }
        fun parseValue(): Any? {
            skipWs()
            if (pos >= s.length) fail("valeur manquante")
            return when (s[pos]) {
                '"' -> parseString()
                't' -> { if (s.startsWith("true", pos)) { pos += 4; true } else fail("littéral") }
                'f' -> { if (s.startsWith("false", pos)) { pos += 5; false } else fail("littéral") }
                'n' -> { if (s.startsWith("null", pos)) { pos += 4; null } else fail("littéral") }
                else -> {
                    val start = pos
                    while (pos < s.length && s[pos] in "-+0123456789.eE") pos++
                    if (start == pos) fail("valeur inconnue à $pos")
                    s.substring(start, pos).toDoubleOrNull() ?: fail("nombre invalide")
                }
            }
        }

        val map = mutableMapOf<String, Any?>()
        expect('{')
        skipWs()
        if (pos < s.length && s[pos] == '}') { pos++; return Fields(map) }
        while (true) {
            val key = parseString()
            expect(':')
            map[key] = parseValue()
            skipWs()
            if (pos >= s.length) fail("objet non fermé")
            when (s[pos]) {
                ',' -> pos++
                '}' -> { pos++; return Fields(map) }
                else -> fail("attendu ',' ou '}' à $pos")
            }
        }
    }
}
