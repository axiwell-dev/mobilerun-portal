// Pont JNI llama.cpp pour l'agent local Fiona (fork Mobilerun Portal).
//
// Wrapper réel des API llama.cpp + mtmd (vision) : chargement GGUF + mmproj,
// évaluation du prompt (texte et image optionnelle), génération token par
// token avec callback et annulation.
//
// NON VÉRIFIÉ : ce fichier n'a pas encore été compilé (pas de NDK/Gradle
// fonctionnel dans l'environnement de développement de ce fork). À la
// première compilation, vérifier les signatures mtmd de la version épinglée
// dans CMakeLists.txt — elles évoluent entre releases.
#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <mutex>
#include <string>
#include <vector>

#include "llama.h"
#include "mtmd.h"
#include "mtmd-helper.h"

#define LOG_TAG "fiona_llama"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

std::mutex g_mutex;
llama_model* g_model = nullptr;
llama_context* g_ctx = nullptr;
mtmd_context* g_mtmd = nullptr;
std::atomic<bool> g_cancel{false};

std::string jstringToStd(JNIEnv* env, jstring s) {
    if (!s) return {};
    const char* chars = env->GetStringUTFChars(s, nullptr);
    std::string out = chars ? chars : "";
    if (chars) env->ReleaseStringUTFChars(s, chars);
    return out;
}

void unloadLocked() {
    if (g_mtmd) { mtmd_free(g_mtmd); g_mtmd = nullptr; }
    if (g_ctx) { llama_free(g_ctx); g_ctx = nullptr; }
    if (g_model) { llama_model_free(g_model); g_model = nullptr; }
}

}  // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_mobilerun_portal_localagent_LlamaCppBridge_nativeLoad(
        JNIEnv* env, jobject /*thiz*/, jstring modelPath, jstring mmprojPath,
        jint nCtx, jint nThreads) {
    std::lock_guard<std::mutex> lock(g_mutex);
    unloadLocked();
    g_cancel.store(false);

    llama_backend_init();
    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0;  // CPU uniquement : GPU Mali/IMG trop variable ici
    const std::string model = jstringToStd(env, modelPath);
    g_model = llama_model_load_from_file(model.c_str(), mparams);
    if (!g_model) {
        LOGE("échec chargement modèle: %s", model.c_str());
        return JNI_FALSE;
    }

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = static_cast<uint32_t>(nCtx);
    cparams.n_threads = nThreads;
    cparams.n_threads_batch = nThreads;
    cparams.type_k = GGML_TYPE_Q8_0;  // cache KV quantifié : RAM économisée
    cparams.type_v = GGML_TYPE_Q8_0;
    g_ctx = llama_init_from_model(g_model, cparams);
    if (!g_ctx) {
        LOGE("échec création contexte");
        unloadLocked();
        return JNI_FALSE;
    }

    if (mmprojPath) {
        const std::string mmproj = jstringToStd(env, mmprojPath);
        mtmd_context_params vparams = mtmd_context_params_default();
        vparams.use_gpu = false;
        vparams.n_threads = nThreads;
        g_mtmd = mtmd_init_from_file(mmproj.c_str(), g_model, vparams);
        if (!g_mtmd) {
            LOGE("échec chargement mmproj: %s", mmproj.c_str());
            unloadLocked();
            return JNI_FALSE;
        }
    }
    LOGI("modèle chargé (ctx=%d, threads=%d, vision=%s)", nCtx, nThreads,
         g_mtmd ? "oui" : "non");
    return JNI_TRUE;
}

JNIEXPORT jstring JNICALL
Java_com_mobilerun_portal_localagent_LlamaCppBridge_nativeGenerate(
        JNIEnv* env, jobject /*thiz*/, jstring prompt, jstring imagePath,
        jint maxTokens, jfloat temperature, jobject callback) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_model || !g_ctx) return nullptr;
    g_cancel.store(false);

    const std::string promptStr = jstringToStd(env, prompt);
    const llama_vocab* vocab = llama_model_get_vocab(g_model);

    // Contexte propre à chaque étape : l'historique est dans le prompt.
    llama_memory_clear(llama_get_memory(g_ctx), true);

    llama_pos nPast = 0;
    if (imagePath && g_mtmd) {
        const std::string img = jstringToStd(env, imagePath);
        mtmd_bitmap* bitmap = mtmd_helper_bitmap_init_from_file(g_mtmd, img.c_str());
        if (!bitmap) {
            LOGE("image illisible: %s", img.c_str());
            return nullptr;
        }
        const mtmd_bitmap* bitmaps[] = {bitmap};
        mtmd_input_text text{promptStr.c_str(), true, true};
        mtmd_input_chunks* chunks = mtmd_input_chunks_init();
        int32_t rc = mtmd_tokenize(g_mtmd, chunks, &text, bitmaps, 1);
        mtmd_bitmap_free(bitmap);
        if (rc != 0) {
            LOGE("mtmd_tokenize a échoué: %d", rc);
            mtmd_input_chunks_free(chunks);
            return nullptr;
        }
        rc = mtmd_helper_eval_chunks(g_mtmd, g_ctx, chunks, 0, 0,
                                     /*n_batch=*/512, true, &nPast);
        mtmd_input_chunks_free(chunks);
        if (rc != 0) {
            LOGE("mtmd_helper_eval_chunks a échoué: %d", rc);
            return nullptr;
        }
    } else {
        std::vector<llama_token> tokens(promptStr.size() + 16);
        int32_t n = llama_tokenize(vocab, promptStr.c_str(),
                                   static_cast<int32_t>(promptStr.size()),
                                   tokens.data(), static_cast<int32_t>(tokens.size()),
                                   /*add_special=*/true, /*parse_special=*/true);
        if (n < 0) return nullptr;
        tokens.resize(n);
        llama_batch batch = llama_batch_get_one(tokens.data(), n);
        if (llama_decode(g_ctx, batch) != 0) return nullptr;
        nPast = n;
    }

    // Échantillonnage : température basse, l'agent veut du JSON stable.
    llama_sampler* sampler = llama_sampler_chain_init(llama_sampler_chain_default_params());
    llama_sampler_chain_add(sampler, llama_sampler_init_top_k(20));
    llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.9f, 1));
    llama_sampler_chain_add(sampler, llama_sampler_init_temp(temperature));
    llama_sampler_chain_add(sampler, llama_sampler_init_dist(42));

    jclass cbClass = callback ? env->GetObjectClass(callback) : nullptr;
    jmethodID onToken = cbClass
        ? env->GetMethodID(cbClass, "onToken", "(Ljava/lang/String;)V") : nullptr;

    std::string output;
    for (int i = 0; i < maxTokens; i++) {
        if (g_cancel.load()) {
            LOGI("génération annulée");
            llama_sampler_free(sampler);
            return nullptr;
        }
        llama_token token = llama_sampler_sample(sampler, g_ctx, -1);
        if (llama_vocab_is_eog(vocab, token)) break;
        char piece[256];
        int32_t len = llama_token_to_piece(vocab, token, piece, sizeof(piece), 0, true);
        if (len > 0) {
            output.append(piece, len);
            if (callback && onToken) {
                jstring jpiece = env->NewStringUTF(std::string(piece, len).c_str());
                env->CallVoidMethod(callback, onToken, jpiece);
                env->DeleteLocalRef(jpiece);
                if (env->ExceptionCheck()) { env->ExceptionClear(); break; }
            }
        }
        llama_batch batch = llama_batch_get_one(&token, 1);
        if (llama_decode(g_ctx, batch) != 0) break;
        nPast++;
    }
    llama_sampler_free(sampler);
    return env->NewStringUTF(output.c_str());
}

JNIEXPORT void JNICALL
Java_com_mobilerun_portal_localagent_LlamaCppBridge_nativeCancel(
        JNIEnv* /*env*/, jobject /*thiz*/) {
    g_cancel.store(true);
}

JNIEXPORT void JNICALL
Java_com_mobilerun_portal_localagent_LlamaCppBridge_nativeUnload(
        JNIEnv* /*env*/, jobject /*thiz*/) {
    std::lock_guard<std::mutex> lock(g_mutex);
    unloadLocked();
}

JNIEXPORT jboolean JNICALL
Java_com_mobilerun_portal_localagent_LlamaCppBridge_nativeIsLoaded(
        JNIEnv* /*env*/, jobject /*thiz*/) {
    return (g_model && g_ctx) ? JNI_TRUE : JNI_FALSE;
}

}  // extern "C"
