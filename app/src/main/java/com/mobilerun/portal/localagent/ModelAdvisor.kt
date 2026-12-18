package com.mobilerun.portal.localagent

/**
 * Choix du modèle selon la RAM du téléphone. Règle de Zaïna : jamais de
 * modèle 0,8B. Qwen3-VL 4B quantifié Q4 si 8 Go de RAM, repli 2B si 6 Go.
 *
 * Repères mémoire (Qwen3-VL-4B-Instruct Q4_K_M) : fichier ≈ 2,5 Go,
 * mmproj vision ≈ 0,45 Go, ≈ 4,5 Gio en mémoire à contexte 8K ; on vise un
 * contexte 4K et un cache KV quantifié pour tenir sur 8 Go avec Android.
 */
object ModelAdvisor {

    enum class Recommendation {
        /** RAM >= ~7,5 Go : Qwen3-VL 4B Q4_K_M + mmproj. */
        VL_4B_Q4,
        /** RAM ~5,5-7,5 Go : Qwen3-VL 2B Q4 + mmproj. */
        VL_2B_Q4,
        /** RAM < ~5,5 Go : aucun modèle accepté par la règle (pas de 0,8B). */
        TOO_LITTLE_RAM,
    }

    const val FOUR_B_MIN_TOTAL_RAM_BYTES: Long = 7_500_000_000L
    const val TWO_B_MIN_TOTAL_RAM_BYTES: Long = 5_500_000_000L

    fun recommend(totalRamBytes: Long): Recommendation = when {
        totalRamBytes >= FOUR_B_MIN_TOTAL_RAM_BYTES -> Recommendation.VL_4B_Q4
        totalRamBytes >= TWO_B_MIN_TOTAL_RAM_BYTES -> Recommendation.VL_2B_Q4
        else -> Recommendation.TOO_LITTLE_RAM
    }

    /**
     * Avertissement si le fichier modèle importé semble trop gros pour la RAM.
     * Heuristique : poids + mmproj + ~1,2 Go (contexte/KV/runtime) doivent
     * laisser au moins ~2,5 Go à Android et aux apps.
     */
    fun fitsInRam(modelBytes: Long, mmprojBytes: Long, totalRamBytes: Long): Boolean {
        val needed = modelBytes + mmprojBytes + 1_200_000_000L
        val budget = totalRamBytes - 2_500_000_000L
        return needed <= budget
    }

    fun describe(rec: Recommendation): String = when (rec) {
        Recommendation.VL_4B_Q4 ->
            "RAM suffisante : Qwen3-VL 4B quantifié Q4_K_M + mmproj (contexte 4K)."
        Recommendation.VL_2B_Q4 ->
            "RAM limitée : Qwen3-VL 2B quantifié Q4 + mmproj. Le 4B risquerait " +
                "de faire tuer l'app par Android."
        Recommendation.TOO_LITTLE_RAM ->
            "RAM trop faible pour un modèle 2B ou plus. Aucun modèle 0,8B " +
                "n'est proposé (règle du projet)."
    }
}
