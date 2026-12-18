# Fiona local-only fork of Mobilerun Portal

Base: droidrun/mobilerun-portal (AGPL-3.0), branch `fiona-local`.
Portal is only the local hands/eyes; the AI brain runs on the local computer
(e.g. Ollama). Nothing in this build should talk to Mobilerun Cloud.

## Disabled at build time (not UI settings)

Flags in `app/build.gradle.kts` -> `BuildConfig`, enforced by
`config/LocalOnlyPolicy.kt`. Re-enabling requires editing the build file
and rebuilding; no toggle, preference or ContentProvider write can do it.

| Surface | Flag | Enforcement |
|---|---|---|
| Cloud reverse WebSocket + reconnect after restart/boot | `ENABLE_CLOUD_REVERSE=false` | `ReverseConnectionService`/`ReverseConnectionRestartReceiver` `android:enabled=false` + early stop in code; `ConfigManager` forces `reverseConnectionEnabled`/`reconnectAfterRestartEnabled` to false; dispatcher rejects `WEBSOCKET_REVERSE` origin and `cloud/*`; ContentProvider cloud-connect/config inserts rejected; no cloud session callback in `PortalApplication` |
| WebRTC streaming (`webrtc/*`, `stream/*`) | `ENABLE_WEBRTC=false` | Dispatcher + `ApiHandler` entry points return `disabled_in_fiona_local_build: webrtc` |
| SMS gateway (`sms/*`, bridge) | `ENABLE_SMS_GATEWAY=false` | Dispatcher + `ApiHandler` + bridge rejected; `TriggerSmsReceiver`/`SmsSendResultReceiver` disabled in manifest; SMS/phone-state permissions removed; SMS reporter not installed |
| File endpoints (`files/*`) | `ENABLE_FILE_ENDPOINTS=false` | Dispatcher + `ApiHandler` rejected; external-storage permissions removed |
| APK install from URL (`install`, self-update) | `ENABLE_APK_INSTALL_FROM_URL=false` | Dispatcher + `ApiHandler.installFromUrls` + `UpdateChecker` (feed check and download/install) rejected; `REQUEST_INSTALL_PACKAGES` removed |

Note: the disabled code is still present in the source tree (dead/unreachable
behind the build flags) to keep the fork mergeable; it is not deleted.

## Network interfaces: loopback only

Before: HTTP `SocketServer` used `ServerSocket(port)` and WebSocket
`PortalWebSocketServer` used `InetSocketAddress(port)` — both wildcard
(0.0.0.0, reachable from the LAN/Wi-Fi, token permitting).

After: both bind `127.0.0.1` only (8080 HTTP, 8081 WebSocket).
Direct Wi-Fi/LAN access intentionally no longer works.
From the computer, use ADB port forwarding (USB or wireless debugging):

    adb forward tcp:8080 tcp:8080
    adb forward tcp:8081 tcp:8081
    curl -H "Authorization: Bearer <token>" http://127.0.0.1:8080/state

`adb forward` connects to the device loopback, so it is compatible.
Auth token checks are unchanged (HTTP Bearer, WebSocket Bearer/query).
`INTERNET` permission is kept because Android requires it even for
loopback sockets.

## Kept

Accessibility tree/state, gestures, global actions, keyboard IME,
screenshots, numbered overlay, clipboard, app launch/stop, local
HTTP/WebSocket + ContentProvider with token.

## Known remaining surfaces (not in this hardening pass)

- Skydive feature (ChatGPT account / WebRTC-like peer, voice) still exists
  in the tree and UI; do not sign in / do not start it. Removing it is a
  follow-up if a strictly no-cloud APK is required.
- Task-prompt/cloud UI code (PortalCloudClient, device sign-in) is present
  but its connection path is cut by the cloud flag; screens may still render.
- Location/contacts/microphone permissions remain (used by kept features /
  Skydive); review before daily use.
- Triggers (notification/alarm) remain; SMS trigger receiver is disabled.

## Verify on the Redmi Note 14

1. Install the debug APK, enable accessibility service + overlay + keyboard.
2. `adb forward tcp:8080 tcp:8080 && adb forward tcp:8081 tcp:8081`
3. `curl http://127.0.0.1:8080/ping`; `/state` without token -> 401, with token -> tree.
4. From another LAN device, `curl http://<phone-wifi-ip>:8080/ping` must fail/time out.
5. `sms/send`, `files/list`, `install`, `webrtc/connect`, `cloud/reconnectAfterRestart/set`
   via local WS must return `disabled_in_fiona_local_build: ...`.
6. Reboot: no cloud reconnect, no reverse-connection notification.
7. Tap/swipe/keyboard/screenshot/overlay still work through the local API.

## Build attempt (2026-12-18, this sandbox)

`gradle :app:assembleDebug` (Gradle 8.7 from ~/workspace/tools, JDK 17 and
21, --no-daemon, --foreground daemon, reduced heap) fails before compiling:
"Could not receive a message from the daemon"; `gradle --status` reports the
daemon "STOPPED (by user or operating system)". The daemon starts and binds
loopback, then is stopped by the sandbox. No APK was produced here; compile
on a normal machine / Android Studio, then run the Redmi checks above.
Manifest XML was validated as well-formed; `git diff --check` is clean.

## Agent local sur l'appareil (llama.cpp)

Le cerveau tourne **sur le téléphone**, pas sur un ordinateur et pas dans le
cloud. Cible : **Qwen3-VL 4B quantifié Q4_K_M** (≈ 2,5 Go + mmproj vision
≈ 0,45 Go) si le téléphone a 8 Go de RAM ; **repli Qwen3-VL 2B Q4** si 6 Go.
Jamais de modèle 0,8B (règle du projet).

### Code ajouté (`localagent/`)

- `ModelAdvisor.kt` — recommandation 4B/2B selon la RAM totale détectée,
  avertissement si le modèle importé est trop gros pour la RAM.
- `LocalModelManager.kt` — import GGUF + mmproj via le sélecteur de fichiers
  dans le stockage privé, inventaire, suppression, contrôle d'espace disque.
  Aucun téléchargement réseau.
- `LlamaCppBridge.kt` + `app/src/main/cpp/llama_bridge.cpp` — pont JNI réel
  vers llama.cpp/mtmd : chargement modèle + mmproj, prompt texte ou image,
  génération avec callback, annulation, cache KV quantifié Q8_0, CPU seul.
  llama.cpp est récupéré par CMake FetchContent (voir `CMakeLists.txt`,
  épingler le tag après le premier build validé).
- `AgentLoop.kt` — boucle agent : arbre d'accessibilité numéroté d'abord,
  capture réduite seulement si arbre pauvre ou demande du modèle, une action
  JSON par étape, validation stricte, confirmation avant actions sensibles,
  arrêt immédiat, limite d'étapes, journal sans texte saisi.
- `AgentAction.kt` / `SafetyPolicy.kt` — parseur d'action strict et
  garde-fous (refus secrets, confirmation envoi/paiement/suppression…).
- Tests unitaires de la logique pure :
  `app/src/test/java/com/mobilerun/portal/localagent/LocalAgentLogicTest.kt`
  (17 tests, exécutés et verts via kotlinc + JUnit hors Gradle).

### Implémenté vs non vérifié (honnête)

- ✅ Logique pure (parseur, garde-fous, choix modèle) : écrite **et testée**.
- ⚠️ Code Android (import modèle, boucle agent) : écrit, **non compilé**
  (Gradle/NDK indisponibles dans l'environnement de ce fork).
- ⚠️ Pont natif C++ : wrapper réel des API llama.cpp/mtmd, **non compilé** ;
  les signatures mtmd de la version épinglée sont à valider au premier build.
- ❌ Branchement concret de `AgentLoop` sur `ActionDispatcher`/capture/UI
  (écran d'import du modèle, bouton d'arrêt visible, dialogue de
  confirmation) : interfaces prêtes, implémentation à faire à la première
  compilation. Ne pas présenter l'agent comme fonctionnel avant ça.
- ❌ Voix française locale : pas encore.

### Performances attendues sur Redmi Note 14 (à mesurer)

Redmi Note 14 4G = Helio G99 Ultra (2× Cortex-A76), 5G = Dimensity 7025
Ultra (2× Cortex-A78). En CPU seul, un 4B Q4 génère de l'ordre de quelques
tokens/seconde sur ce type de SoC : une étape d'agent (prompt arbre +
action JSON courte) prendra vraisemblablement **plusieurs secondes**, plus
avec capture d'écran. Chaleur et batterie à surveiller sur les longues
tâches ; limiter les étapes et préférer l'arbre texte à la vision.
