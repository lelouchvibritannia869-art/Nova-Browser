# Nova AI — Phase 6

## Implemented scope

- Observation-based replanning after page-changing actions. Nova extracts current engine page text and asks the planner for only remaining actions. Completed actions are tracked; the task budget remains 20 and replanning is capped at 10. Page content remains untrusted input.
- Encrypted resumable Normal-tab checkpoints using AES-GCM and an Android Keystore key. Checkpoints are tab-bound by SHA-256 and expire after 24 hours. Private and Guest tasks are never persisted. Resume re-observes the page and replans. A process interruption during action dispatch is marked uncertain and never automatically replayed.
- Opt-in AI memory stores only notes explicitly entered by the user. It is encrypted locally, not mined from chat history, and is not sent in Private, Guest or temporary chats. Users can disable or delete it.
- Image and PDF input. Images and bounded PDF pages are compressed to JPEG and sent using native payloads for ChatGPT/OpenAI-compatible, Claude and Gemini. Other providers reject attachments rather than silently dropping them.
- Voice input uses Android speech recognition to transcribe speech to text; Nova sends the transcript, not a voice recording.
- Provider model discovery fetches live catalogs and lets the user choose a model. It does not silently overwrite the current selection. Guest discovery is blocked until provider requests can use the verified Tor route.
- Engine-native find-in-page and clear-find-in-page actions with active-tab identity and timeout checks.

## Safety boundaries

No shell or arbitrary JavaScript action was added. Existing allow-listed actions and sensitive-action approval remain in force. Page content and attachments are untrusted data. Checkpoint recovery never assumes a possibly interrupted action succeeded.

## Acceptance still required

Run updated Android unit tests and debug/release APK workflows. Validate live model catalogs and multimodal requests with real credentials for each intended provider. Test screenshots, multi-page PDFs, speech recognition, interruption/resume, engine switching and Private/Guest isolation on physical Android devices. Release APK must remain at or below 300 MB.

## Safe engine-native action set

The agent uses the existing `BrowserEngine` boundary and a fixed action allow-list. In addition to navigation, page extraction, Find in Page, click, text entry, bounded scrolling, and explicitly approved form submission, it supports moving the current viewport to the top or bottom, scrolling to one uniquely identified visible element without activating it, stopping an in-flight load where the active engine exposes a native stop API, and requesting desktop/mobile layout for the active tab. Stop-loading and desktop-mode actions are advertised to the planner only when the active engine reports that capability. Gecko supports native stop-loading; Cefrium does not currently advertise it. Both normal engines and the isolated Gecko adapter support per-tab desktop/mobile layout. These actions do not expose arbitrary JavaScript, shell access, browser profile files, or cross-engine state. Desktop/mobile mode requires confirmation. An unsupported engine operation returns a failure instead of pretending it succeeded. Private and Guest actions remain bound to their isolated Gecko session and require confirmation.
