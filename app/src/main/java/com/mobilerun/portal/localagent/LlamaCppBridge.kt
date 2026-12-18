package com.mobilerun.portal.localagent

/**
 * Pont JNI vers llama.cpp (voir app/src/main/cpp/llama_bridge.cpp).
 *
 * État honnête : le code natif est un vrai wrapper des API llama.cpp/mtmd,
 * mais il n'a PAS encore été compilé ni exécuté (Gradle/NDK indisponibles
 * dans l'environnement de développement de ce fork). La première compilation
 * sur une machine normale validera les signatures exactes de la version de
 * llama.cpp épinglée dans CMakeLists.txt.
 */
object LlamaCppBridge {

    @Volatile
    var nativeAvailable: Boolean = false
        private set

    init {
        nativeAvailable = try {
            System.loadLibrary("fiona_llama")
            true
        } catch (e: UnsatisfiedLinkError) {
            false
        }
    }

    /** Callback de streaming, appelé depuis le thread d'inférence. */
    fun interface TokenCallback {
        fun onToken(piece: String)
    }

    /**
     * Charge modèle GGUF + mmproj optionnel.
     * @param nCtx contexte en tokens (4096 recommandé sur Redmi Note 14)
     * @param nThreads threads CPU (2 cœurs performants : 4 est un bon départ,
     *                 à mesurer ; trop de threads chauffe sans accélérer)
     * @return true si chargé
     */
    external fun nativeLoad(
        modelPath: String,
        mmprojPath: String?,
        nCtx: Int,
        nThreads: Int,
    ): Boolean

    /**
     * Génère une réponse. Bloquant : appeler depuis un thread d'arrière-plan.
     * @param imagePath JPEG/PNG optionnel (capture réduite), nécessite mmproj
     * @return texte complet généré, ou null en cas d'erreur/annulation
     */
    external fun nativeGenerate(
        prompt: String,
        imagePath: String?,
        maxTokens: Int,
        temperature: Float,
        callback: TokenCallback?,
    ): String?

    /** Demande l'arrêt de la génération en cours (thread-safe). */
    external fun nativeCancel()

    external fun nativeUnload()

    external fun nativeIsLoaded(): Boolean

    fun load(modelPath: String, mmprojPath: String?, nCtx: Int = 4096, nThreads: Int = 4): Boolean {
        check(nativeAvailable) { "Bibliothèque native fiona_llama absente (build NDK requis)." }
        return nativeLoad(modelPath, mmprojPath, nCtx, nThreads)
    }

    fun generate(
        prompt: String,
        imagePath: String? = null,
        maxTokens: Int = 256,
        temperature: Float = 0.2f,
        callback: TokenCallback? = null,
    ): String? {
        check(nativeAvailable) { "Bibliothèque native fiona_llama absente (build NDK requis)." }
        return nativeGenerate(prompt, imagePath, maxTokens, temperature, callback)
    }

    fun cancel() {
        if (nativeAvailable) nativeCancel()
    }
}
