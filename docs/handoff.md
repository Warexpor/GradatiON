# Handoff (2026-12-21, 3.2.2 release)

Version 3.2.2 (versionCode 30202): `appVersionPatch` 2, CHANGELOG `## 3.2.2`, fastlane `30202.txt`, README bumped. Carries the RP prompt cleanup (`RpPromptEngine.buildSystemPrompt` drops the `FULL UNRESTRICTED MODE` jailbreak wall, `TABOOS` list, rigid action/dialogue/action sandwich, and `*[what you do]* / "[what you say]"` placeholders in favor of a lean `## Guidelines` block; LLM mode trimmed too), `RpPromptEngine.foldOpeningGreeting` folding leading assistant greeting turns into `## Opening Scene` inside `system` on the wire (`ChatViewModel.trimMessagesForApiMemory` also drops orphaned leading assistant turns when history trims, keeping `system -> user -> assistant` order and byte-identical `system` prefix for KV/prompt caching), and a single concise `CONTINUE_DIRECTION` without meta-UI wording (`RpAutoMemory.isMachinery` recognizes both new and legacy Continue turns). Installs over 3.2.1 with the same signing key. Phone check: send Turn 1 and Continue against LM Studio (`gemma-4-12b-humanrp-versatile-v5`) and confirm smaller Turn 1 token count, `system -> user` order, and no bracketed-quote artifacts.

# Handoff (2026-12-20, 3.2.1 release)

Version 3.2.1 (versionCode 30201): `appVersionPatch` 1, CHANGELOG `## 3.2.1`, fastlane `30201.txt`, README bumped. This carries the phone bug batches, the one-file roleplay backup, and the RP Continue cache fix (below). Two full-suite finds rode along: `followStreamingEdge` crashing when the adapter's final-swap callback landed after the view was gone (guarded; the frame callback already was), and `demoModelStreamsWithoutKey` asserting one rotating demo script's wording (now either script's opening). Full suite (`-Pfull`, 1608 tests) passes here apart from the same 6 pre-existing Windows-environment failures (`DatabaseMigrationTest` x4 driver/path, `ScenePhotoTest` x2; identical on the untouched tree), so `release.sh` runs with `SKIP_TESTS=1` on this machine after that separate full run. Branches: local and remote already hold only `dev` and `main` (verified by `ls-remote` and the API); release tags stay. The original release key is gone: it is not on this machine (searched the profile, Documents/Downloads/Desktop at any depth, and WSL) and GitHub holds no signing secrets, so the owner authorized a replacement. A new key was generated with `scripts/make-release-key.sh` into `C:\Users\amicu\.gradation-release` (storeFile rewritten to a Windows path for Gradle), and `docs/release-cert.sha256` now carries its fingerprint. Consequence: 3.2.1 cannot install over 3.2.0 or earlier — uninstall first, chats go with it unless a roleplay backup was exported; the changelog says so. Back the new folder up (password manager + offline) and consider adding the four `GRADATION_*` GitHub secrets so CI can sign future releases. Then tag `v3.2.1`, push it, and put `build-out/gradation-3.2.1.apk` (+ `.sha256`) on the GitHub release. Phone check: uninstall 3.2.0, install 3.2.1, confirm a fresh chat works and the backup import restores the library.

# Handoff (2026-12-20, RP Continue prompt cache)

RP Continue no longer changes the system prompt. It used to inject `CONTINUE_DIRECTION` (plus any scene note) into the system instruction block on every Continue, so the request prefix diverged from the previous turn and the provider prompt/session cache missed wholesale. The direction now rides in the hidden tail user turn (`RpPromptEngine.continueTurn()`: direction, optional scene note, one-liner last), the same turn main Chat Continue already used; regenerating a Continue bubble and the fresh-rewrite carry-on route theirs through the tail too, and `RpAutoMemory.isMachinery` recognizes the combined turn. The system prompt is then byte-identical to the previous turn's unless lore/facts/memory genuinely changed. Verified: focused suites (`RpContinuationTest`, `RpAutoMemoryTest`, `RpScreenshotTest.rpConversationContinueDark`) pass. Phone check: with a provider that reports cached tokens, Continue in RP should show cache hits instead of a full-price re-read (lore actually triggering this turn can still change the prompt, as on any send).

# Handoff (2026-12-19, one-file roleplay backup)

Settings > Data & privacy gained Export/Import roleplay backup (`RpBackupFile.kt`, wired in `SavedChatsViewModel` + `SettingsDetailFragment.bindData`). One ZIP: `manifest.json` (format/version/counts), `lorebooks.json`, `characters.json` (portraits/wallpapers as binary entries by position, not Base64), `personas.json` (presets + LLM-mode block), `photos/personas/*`, `photos/scene/*`, and one `chats/NNNN.json` per RP session (LLM chats included, forced RP mode on import). Export streams to a cache ZIP through `BackupIo.publish` to a user-picked folder, so it survives uninstall; import scans first (manifest, overwrite counts, confirm dialog), then restores lorebooks, photo files, characters (photo bytes folded back into the Base64 fields), personas, then chats one at a time through the existing import transactions and side logs. Chats always append as new copies; characters/lorebooks merge by exportKey/name.

Payload extensions that also lift the older backups: chat sessions now carry facts prev/paused/watermark and fork-edit cut/from (writer, `ImportedChatMeta` apply, chat import), and character exports carry persona choice + show-persona (`writeCharacterBackupFields`, sanitized photo name). Persona photo files only travel in the ZIP backup, not the plain character JSON. Caps: 64 MB per JSON entry, 4 MB per photo, 100k entries, 50k messages per chat, 1 GB picked file. Tests: `RpBackupFileTest` (export-wipe-import round trip, scan rejections, traversal entries ignored); logic suite green apart from the 6 pre-existing Windows failures. Phone checks: export to Downloads and confirm the file opens as a ZIP; delete the dev app's data (or use a second phone), import, and confirm characters, a chat's facts/swipes/branch, persona and photos are back; import the same file twice and confirm chats duplicate by design while characters update in place. Two same-model reviews of this batch (engine + integration) landed fixes in the follow-up commit: per-chat decode failures now skip instead of aborting the import (with a skipped count in the notice), character import runs in photo-bounded batches, removed-vs-torn portraits round-trip correctly, the deleted-character remap rides inside side-log resume, entry count is checked from the ZIP directory before opening, restored photo bytes are capped in aggregate, the manifest's format/version are required, the personas block commits atomically, chats attach by export key only, the confirm gate covers the LLM block, Settings operations serialize behind a ViewModel mutex with a rotation-surviving pending confirmation, persona text is capped, and the round-trip test asserts byte-level photo restores and fork content. A verification review of those fixes then caught retained imported rows defeating the batch memory bound, the aggregate photo cap firing only after writing, the exporter retaining every encoding, and the tombstone take preceding its remap; the hub's live-VM remap fixups, the dialog's back-dismiss trap, and an unbounded re-scan loop were also fixed or capped.

# Handoff (2026-12-19, second phone batch + review of the first)

Both batches are on `dev` locally (first batch committed, second batch these changes; neither pushed). Verified here: `assembleDev`, logic suite (same 6 pre-existing Windows failures), RpScreenshotTest, and the touched ScreenshotTest methods incl. four new regression tests.

- Opening another chat no longer shows the previous transcript: `loadChatInternal` clears messages/fork/swipe once the new rows are fetched, before parsing. A failed fetch still leaves the old chat up.
- Jump-to-bottom glides at the last row with a position-targeted LinearSmoothScroller (SNAP_TO_END) instead of an estimated pixel distance with a retry loop that ended in an instant snap. The far-distance fade-and-cut opening is unchanged.
- Facts controls already existed (Memory page: Update facts now, Rebuild, Undo, Pause in this chat; global switch on the Style page). The Memory panel tile now shows "Facts paused" when auto facts are off here or globally, so the state reads at a glance.
- Independent reviews of the first batch (two same-model subagents, VM and UI halves) found, and this batch fixes: New Chat from a saved thread no longer wipes its parked draft/staged photo while the async transition is pending (the open-session observer parks them on landing; `discardStagedForNewChat` guards the three call sites); clear-chat share/preset handoffs defer `consumeSharedText[autosend]` until the transition lands, so the send is not refused as "still opening"; single-message Delete in main Chat refuses while a reply streams instead of cancelling it; Continue is not offered on an error bubble; expanded user action rows also clear on blank-thread paths (`setMessages` empty branch); truncated RP-home previews keep entity/`<br>` folding (`RpChatSummaries.foldLine`); new tests drive Continue through the send button and leave mid-stream only after real reply text arrives.
- Phone checks: open one long chat then another (no ghost of the first); jump-to-bottom from the top of a long chat (one glide, lands at the end); pause facts on the Memory page and reopen the panel (tile says Facts paused); share text with clear-chat into a fresh chat; New Chat from a saved thread with an unsent line and a staged photo (both still there on reopen).

# Handoff (2026-12-19, owner's phone bug list)

Owner-reported round, all on `dev` (not pushed; phone check pending). Verified here: `assembleDev` (minified + lintVital), logic suite (1443 tests; only the 6 pre-existing Windows failures in DatabaseMigrationTest/ScenePhotoTest, confirmed identical on the clean tree), ScreenshotTest (160, incl. two new tests) and RpScreenshotTest.

- Leaving a chat mid-stream no longer cancels the turn. `beginSessionTransition` used to cancel first and snapshot the truncated reply (RP discarded the partial); it now joins `networkJob` first, then runs the old cancel/autosave/epoch sequence with the reply landed. Stop during the wait still cancels the turn itself. `startNewChat` routes through the same funnel. Leaving during the RP prep phase (before the network starts) still aborts the send, as before.
- RP character list first load: previews come from one `lastMessagePrefixes` query (chunked 200) instead of a full-message load per character, rows are built once instead of twice and patched with previews, and the build/preview parsing runs on Dispatchers.Default instead of Main. `RpAvatars.bind` does one `hasAvatar` check instead of two-plus file ops. A truncated (480-char) prefix goes through `HistoryList.preview` so it never shows raw JSON.
- Main Chat gains Continue (empty composer, thread ends on a reply, no open Edit) reusing the RP beat machinery: hidden prompt in the API request only, reply is its own bubble, pieces sew together on the wire. A Continue bubble has no Regenerate button (its predecessor is a reply, not your line); delete it and Continue again.
- Main Chat gains single-message Delete for both roles (generalised `deleteMessageOnly`; RP keeps `deleteRpMessageOnly` as a wrapper). One dialog in both modes: primary removes only that message, secondary "Delete this and everything after" is the old cut. Assistant ⋮ menu now shows Delete in main Chat too.
- Long-press on a user bubble no longer copies; the copy button is the only copy path. The copy button's own long-press (raw markdown) is unchanged.
- Expanded user action rows no longer leak into the next chat: `clearCache()` now clears `userActionsExpanded` (the key is content-derived, so identical words in another chat reopened it).
- Branches: hand-editing the newest reply in main Chat parks the old wording as a branch (`updateMessageAt` last-message case; mid-chat hand edits still edit in place, RP still versions in place). RP Edit while a reply runs now refuses before touching the composer (previously it opened the edit and sent over the live tail with no branch). `truncateWithoutFork` drops parked branches when its cut lands below the fork cut instead of leaving a stale `forkIndex`, and `showForkBranch` refuses a switch whose cut is past the end of the transcript instead of coercing and splicing both branches together.
- Phone checks: send in Chat and in RP, leave to another chat mid-reply (the switch waits, the reply finishes and is in History; Stop still stops it); RP list first open speed; Continue in main Chat on a long answer; delete a middle reply in main Chat; hold a user bubble (nothing copies); expand a user row, move to a chat with the same words (row stays closed); hand-edit the newest main reply, flip branches both ways.

# Handoff (2026-10-17, 3.2.0)

- Branches are now `dev` (work) and `main` (released code); every other branch was deleted. `dev` is merged into `main` for each release.
- Version 3.2.0 (versionCode 30200): CHANGELOG `## 3.2.0`, fastlane `30200.txt`, README bumped. Needs the signed build (`scripts/release.sh` with `~/.gradation-release`), a phone install over 3.1.1, then tag `v3.2.0` and a GitHub release with the APK + `.sha256`.

# Handoff (2026-10-17, RP in-chat branches)

- RP now branches inside the chat like the main chat (same `ForkBranches` cut model). Edit on your line, and Regenerate on a buried reply (button or menu), park the story after that point as a branch. The switcher sits on your line (for a Regenerate, the line above the redone reply), so a reply's own version arrows stay free. Each branch keeps its reply versions (`forkVersions`, stored in the fork blob via `ForkLoad.encode`); switching swaps them with the live `rpSwipeState`. `RpEditUndo` is gone: RP Edit uses the composer edit mark and `preCut`, like Chat.
- A buried Regenerate that fails or is stopped before any words rolls back to the pre-cut state (`rollBackEmptyRpBranch`). Edit/Delete are refused while a reply or redo runs (`refuseRpCutWhileBusy`). Rewrites and version swipes above an open Edit's cut survive its Cancel (`keepInPreCut`). Pictures named only in another chat's fork blob are kept (`rpSwipeNamesPhoto` scans fork blobs); deleting a chat or the cut cleans its branch pictures.
- Also: an open Edit's cut and the branch it came from are saved (`chat_fork_edit_cut_`/`_from_`), so Cancel survives a reopen and lands on the right story; read-aloud follows its message when rows shift (`followSpokenMessage`); each parked RP branch keeps its Facts and watermark (`BranchFacts` in the fork blob), swapped in on a branch switch without touching Undo.
- Jump-to-bottom button (`updateJumpToBottom`): distance is measured off the last row when laid out (the scroll-range estimate swung by screens with mixed row heights), re-checked on every layout (global layout listener) so deletes, branch flips and keyboard moves update it, hidden over Code / the RP characters list / the expanded composer, hidden from tap until the glide lands, hidden while the reply follow catches up, and uses 160/96dp show/hide edges. Test: `ScreenshotTest.jumpButtonOnlyWhenTheEndIsBelow`.
- Phone checks: RP Edit an older line, send, flip branches; Regenerate a buried reply, flip back; Stop a buried regenerate early; the stale Regenerate button after Continue is gone.

# Handoff (2026-10-13, RP and chat audit fixes)

- From a read-only audit of RP and the chat harness. Fixed on `dev`:
  - Stop keeps what arrived. RP: the partial is the reply (a new version on a regenerate); only an empty stop rolls back. Main chat: an error mid-stream keeps the partial and puts the error under it.
  - Main-chat branches: any number per chat (`ForkBranches`, stored by `ForkLoad.encode`; two branches keep the old blob shape). One cut point; a deeper cut keeps the whole tail as a branch, a shallower one moves the cut up and carries every branch. Edit Cancel restores the exact pre-cut state from memory (`preCut`).
  - RP Edit can be cancelled (banner) until sent: transcript, versions and pictures come back (`RpEditUndo`, pictures held meanwhile).
  - RP reply menu: Regenerate (in place, as a version, on replies with story after them) and Delete.
  - Facts: watermark persisted (`rp_facts_run_<id>`), long backlogs caught up in batches, two failures in a row skip ahead, regenerations no longer write facts, cuts clamp the watermark, measured system prompt drives the trigger. Memory page: Update now, Rebuild, Undo (`rp_facts_prev_<id>`), Pause in this chat.
  - Rewrite of a Continue piece no longer merges it with the piece before on the wire. Leak filter keeps "Important:" story lines. Lore: always-on text does not chain keyed entries; an oversized match is skipped instead of ending the fit. Card import keeps a same-named book's on/off and an existing character's style/prompt.
  - Error bubbles: Regenerate in main chat, sent to the model as a neutral note. Leaving a new chat before its first answer saves it. LAN `<think>` leaks stripped in the main chat. Persona portrait survives rotation; a blank persona no longer switches personas on.
- Not done: a save waiting in line can still undo a History rename; lorebook keys with commas still split; Continue mid-word joins with a space on the wire; alternate greetings not imported; process death mid-first-reply still loses the line.
- Phone checks: Stop mid-reply and mid-regenerate (RP and main), Redo three times in main chat (1/4 counter), Edit then Cancel in RP, Memory page buttons.

# Handoff (2026-10-06, 3.1.1)

- `main` is at 1bdf7610: 3.1.0 plus only the jump-buttons fix (versionCode 30101, CHANGELOG `## 3.1.1`, fastlane `30101.txt`). Not signed or tagged yet: run `scripts/release.sh` where the key is, install over 3.1.0, then `git tag v3.1.1 && git push origin v3.1.1`.
- `dev` has main merged in and carries the unreleased RP harness work (history fitted to the model window, neutral format sample, late style reminder, card import; see CHANGELOG `Unreleased`). Still needs a phone check.
- Code-mode screenshot tests (`CodeModeScreenshotTest`) are flaky in full runs: a different visibility assertion failed in each of three full runs, and the class passes alone. Not touched.

# Handoff (2026-10-05, 3.1.0 release prep)

- Version 3.1.0 (versionCode 30100). CHANGELOG `## 3.1.0`, fastlane `changelogs/30100.txt`, README, help and the
  showcase screenshots are updated. `dev` is fast-forwarded into `main`.
- Not done here: the signed build. Cloud sessions have no release key, so run `scripts/release.sh` on the machine
  with `~/.gradation-release`, install over 3.0.0 on the phone and open an old chat, then
  `git tag v3.1.0 && git push origin v3.1.0` and attach `build-out/gradation-3.1.0.apk` + `.sha256` to the release.
- System back inside a Roleplay chat returns to the characters list (same path as the top-left arrow).

# Handoff (2026-10-05, per-character personas)

- Personas are per character: `rp_persona_for_<id|llm>` holds an `RpPersonaChoice` (name, about, photo, on).
  The plain persona getters/setters act on the open character (LLM mode, else the active one); with no
  character open they read nothing and write nothing (Save still adds to the saved list). No entry means
  none selected, so a new character starts without one. `migrateRpPersonaPerCharacter` runs once at launch
  and copies the old shared persona to every existing character and LLM mode.
- Your persona's portrait and name sit above your lines in Classic and Bubbles (not Book), when this chat's
  persona is on and named. Layout page switch, per character, on by default (`rp_show_persona_<id|llm>`).
- Fixed: an earlier reply's versions control could stay hidden after a send (drawn while the answer was
  the thinking placeholder). `getRpVersionNav` now treats a reply with a user line after it as earlier.

Phone: pick a persona with one character, open another (none, switch off), pick a different one, go back
(the first is still there). Existing characters keep the old persona after the update. Send in Classic and
Bubbles (your name and portrait over your line), turn it off on Layout, and check Book shows neither.

# Handoff (2026-10-04, second app-pass merge and polish)

`gradation/app-pass` at `8b23525d` (198 commits, PRs #137 to #221) is fast-forwarded into `dev`.
Its per-PR notes (111 entries) are in `git show 8b23525d:docs/handoff.md`; CHANGELOG.md Unreleased lists the
changes. In short: Code session transcript on one glass sheet with a running rail, Code home as a remote for agents,
spacing passes on Code cards; a long Settings pass (glass dialogs, library overflow menus, live prefs while Settings
sits on Chat, range errors, spoken switch names); import, pairing, LAN address, lore, History preview and away
notification edge cases; database recovery hardening (hold folder, SQLCipher export keyed like Room).

Fixed in the polish pass after the merge:
- Roleplay reopened the last chat instead of the character list you left it on. The draft a tab switch restores
  behind the list fired the "thread opened" signal; only a row you tap does now (`loadChatInternal(openedByUser)`).
- Editing a preset said "Create preset": the title was set before the preset loaded.
- Local models page showed `LAN fetch failed (ollama): LAN endpoint not configured`. With no address it now says
  where to set it, and errors name the provider as shown (`LanProviderNames`).
- Dead pre-Android-11 outline branch in `GlassDrawable` (minSdk is 31) and its two tests, which could not boot.
- `RegexSourceTest` misread `\\p{L}` in plain strings as a bare `}`.

Phone, most important first:
- Roleplay: leave from the character list, switch to Chat and back (the list); leave from a chat (that chat).
- Code: run the demo session (rail follows rows, ring orbits the running step); an edit approval and a plan card.
- Settings: library rows open from the overflow; Voice and Advanced changes apply while Chat is behind Settings.
- Notify when away on: finish a turn, send another, leave, finish again (the phone buzzes once per turn).
- Local server: open the model list with no address set (the notice says where to set it).
- Install over a build with chats (History intact, no set-aside notice).

# Handoff (2026-10-01, Cursor's app pass merged)

`gradation/app-pass` (about 50 Cursor PRs, 67 commits) is merged into `dev`. The per-branch notes
are in that branch's history (`git show origin/gradation/app-pass:docs/handoff.md`); CHANGELOG.md Unreleased lists
the changes. In short: chat saves keep their snapshot through a leave and never overwrite a newer one; forks, swipe
versions, pins, facts and unsent lines travel with saves, exports and imports; database recovery keeps the old file
and its key in a no-backup vault; RP photos live as app files with the JPEG in the message as a fallback; History
groups by day and shows drafts; Code mode reconnects without doubling, keeps approvals, and handles Cursor Agent.

Fixed at merge (review): leaving a chat mid-reply saved the "thinking..." bubble; Regenerate or Edit in Chat
deleted the photo the other branch still named; leaving an RP greeting nobody answered added a History row.
`ScreenshotHarness.settle()` now steps in 50 ms, since a mode switch lands the leaving chat's save first.

Phone, most important first:
- Install over a build that has chats: they still open, with pins and facts.
- Leave a chat while a reply is pending (no stuck thinking bubble). Open an RP character and leave without writing (no new History row).
- Chat: send a photo, Edit or Regenerate it, switch back to the old branch (the picture still opens).
- Export chats, delete a pinned one with facts and another branch, import (all of it is back).
- RP photos: send one, leave and come back, swipe versions, Rewrite, Edit. Rewrite with Undo.
- Unsent lines: type in one chat, open another, come back; kill the app and relaunch.
- Tab switches feel instant (each one now waits for the leaving chat's save).
- Code: drop the link mid-reply and during an approval; on Cursor Agent answer a question, then approve a command.

# Handoff (2026-10-01)

## Code reconnect reliability (2026-10-01)
On `cursor/code-reconnect-reliability-05bf` (PR into `gradation/app-pass`). Four fixes, unit-tested (`CodeProtocolTest`, `CodeBridgeBackendTest`, `WebSocketTransportGenerationTest`):
- Already-applied bridge seqs are dropped, including the boundary seq of a gap refill, so a replay cannot append a text chunk twice.
- Outbox flush is single-flight, so resume and the connected-queue retry cannot deliver one queued prompt twice.
- Optimistic user bubbles match the bridge echo on trimmed text.
- WebSocket open/send/close share one lock: a second connect during open does not leak a socket, and send after retire returns false.

Phone still has the polish-wave checklist below. Not on a device: drop Wi-Fi mid prompt, and a prompt with leading spaces, to see one bubble and one turn.

## Stability pass (2026-10-01, database recovery)
On `cursor/db-recovery-hardening-700c`, targeting `gradation/app-pass`.
- Recovery used to delete the only wrapped SQLCipher passphrase after moving `chat_database` aside, so the backup could not be opened. The wrapped blob is now copied under `chat_db_passphrase_unreadable_<stamp>` before the active one is replaced. A pending-recovery stamp covers a process death between the move and the fresh database. A taken stamp uses the next free one, and a failed move puts the files back.
- Plaintext-to-SQLCipher keeps `chat_database.pre_sqlcipher` until the encrypted file has opened. If that open fails, the plaintext copy is restored and tried once before a fresh database is minted.
- A corrupt Code prefs session list used to decode as "nothing" and was then deleted. It now stays for the next launch, and Room rows still load.
- Chat export writes one session at a time to a cache file, then copies it. The destination is not opened until the cache file is complete.

## Polish wave 2 (2026-10-01)
Clears every wave-1 leftover. Suite (`-Pfull`) and `assembleDev` pass. Also: Code composer buttons 40dp like Chat; Code strings use plurals and "Thinking view"; lint is clean (unused resources, dead commented-out menu code and the `ktor-client-android` engine removed); the History and RP home lists open the DB on IO; Chat memory's value in Advanced matches the other row values. Schemas 1-3 are hand-reconstructed (history is squashed), so the migration test proves the SQL against them, not against byte-exact old installs. Phone: the wave-1 checklist below, plus a self-signed LAN server (first request pins; toggle Trust off/on after a cert change) and each Settings section.
- Chat shell: `item_message_ai.xml` is flat (root + `messageContainer`, no `aiGroup`). Grid pass: AI row padding 8/12/8/8, user row end 8, both bubbles 16/12, composer margin 16, composer buttons and model pill 40dp (hit area still 44 via `TouchTargets`), History divider inset 56 with the drawer icons at 24dp so it still meets the text, `GlassNotice` 16/12. Print export CSS is neutral grays; its user/reply selectors key on the inline padding, not the old blue/green hues.
- One app-level TTS: `TtsHolder` (lazy on first `whenReady`, `hold`/`release` by screen, 60 s idle shutdown, shutdown on UI-hidden trim unless speaking). `ChatFragment` and `RpVoiceFragment` never keep the engine, they ask again each use. Utterance ids tell screens apart: chat reads/saves use `tts_utterance` / `TTS_SAVE_*`, the voice page uses `rp_voice_preview`. Phone: first read-aloud after a cold start (small delay before the stop icon), voice page after backgrounding, WAV save.
- DESIGN.md truths: History wordmark is Iceland (unused Michroma font removed), user bubbles are a flat gradient, help.md says "swipe right".
- Settings (audit-glass 17): `fragment_settings_detail.xml` is now just toolbar + scroll + `settingsSectionContainer`; each section is `fragment_settings_section_{appearance,voice,haptics,models,advanced,data}.xml` (same ids), and `SettingsDetailFragment.inflateSection` inflates and binds only the open one (`bindHaptics/Models/Advanced/Data` split out of the old `bindAllControls`). Anything looking up a settings view id by `findViewById` must expect null when that section is closed (`ChatMemoryDialogFragment` already does).
- Background photo: `onPhotoPicked` is now set when the Appearance view binds (not on tap) and cleared in `onDestroyView`, so a result that lands after a rotation refreshes the new picker.
- Data (audit-core 7, 14, 17): session ids come from the database only (`ChatDao.insertSessionAndMessages` returns the generated id, `overwriteIfExists` is an `@Update` that writes nothing when the chat was deleted; no MAX+1, no REPLACE; `ChatSessionSaver.save` returns the id or null). `AppDatabase.build` retries once, then moves `chat_database` (+ -wal/-shm/-journal) to `chat_database.unreadable-<ms>` (never deleted), mints a new passphrase (`resetChatDbPassphrase`) and sets a flag that `ChatViewModel` turns into a one-time notice. `ChatViewModel`/`SavedChatsViewModel` open the DB lazily (warm-up on IO), no longer in init on Main. `exportSchema = true`, schemas in `app/schemas` (1-3 written by hand from the migration SQL, 4 comes from the build; commit it), `DatabaseMigrationTest` walks every migration.
- LAN "trust self-signed" is trust on first use: `LanCertPins` / `LanCertPinInterceptor` pin the leaf SHA-256 per host:port in prefs, mismatch fails with `error_lan_cert_changed`; turning the setting off clears the pins. The handshake still accepts any cert (needed for first use), the network interceptor refuses before any request byte is sent. A CA-signed LAN cert that renews will also trip it (toggle off/on).
- HTML/EPUB export CSS in `ChatViewModel` is neutral grays (copy button too, emoji labels dropped); "No response received." and "Your answer is ready." live in `strings_chat_core.xml`.

## Polish wave 1 (2026-10-01)
Six parallel audits (chat shell, chat core, Roleplay, Code, glass/voice/settings, resources/docs/build), then six workers on disjoint file sets, then one build. Everything is in CHANGELOG.md Unreleased. 574 tests pass (`-Pfull`), `assembleDev` builds. Nothing verified on a phone yet. Phone checklist, most important first:
- Streaming: a slow model past 5 minutes; kill Wi-Fi mid-reply (partial stays, notice says it may be incomplete); Stop mid tool run then send again (no 400).
- Voice: dictate, tap send before the transcript lands (send waits, notice), the X while transcribing, phone recognizer idle stop at 90 s, "Open settings" when the mic permission is denied for good.
- GlassNotice everywhere a toast used to be: missing key on send, save with an empty character name, export/import, copy on a reply (check + haptic), "Open folder" action after a tool writes a file.
- Biometric lock: one bad read keeps the prompt; 30 s away re-locks; camera/gallery trip does not.
- Roleplay: History page delete (including the open chat), Memory back with edits, wallpaper remove confirm, rotation mid-edit in the character editor, library row ⋮ menu, empty home CTA.
- Code: approval buttons lock on tap, expire on Stop; session screen states and banner tap; dot on the Code tab; swipe-away undo; cold start from an away notification.
- Settings rows show values; dialogs show field errors; theme switch keeps the liquid mark alive; animations-off in developer settings snaps everything.
- Background photo from a portrait camera shot is upright; power saver flips glass to solid and stops the loops.
Leftovers from this list were all done in wave 2.

## Handoff (2026-09-29)

## Unreleased (after 3.0.0)
`main` is merged into `dev` (only the cert fingerprint commit differed). Work since then, all unverified on a phone:
- RP panel pages pass (2026-09-30, evening). The sheet dropped by its own height after back from a page: `CoordinatorLayout` params had `gravity = BOTTOM`, and `BottomSheetBehavior` adds its offset from the top on every layout, so any in-place content swap doubled it; the gravity is gone and `rpPanelPagesDark` walks every tile page and back asserting the sheet's top. Pages share `RpPageKit` (tile drawing as a 96dp hero with a caption, section labels, `rp_bg_card` cards of 56dp rows with hairlines, footnotes, pinned Save that rides the keyboard). Layout picks from three drawings with a ring on the chosen one; Wallpaper shows a phone-shaped preview; Voice lists Default at once and adds engine voices when TTS is up (rebind swaps only its own segmented listener; `GlassSegmentedGroup` keeps its thumb listener); Style (`RpSettingsFragment`, titled by `newInstance(title)`) is Writing / Story / Mode cards with footnotes. Avatar photos: `AvatarPicker.launch(anchor)` shows a `PickerPopover` under the portrait with Gallery (`ACTION_PICK` on MediaStore images, falls back to the picker) and Photo picker; `sheet_avatar_source` and the Files option are gone. Phone: Gallery opening the phone's own app, the card position under the portrait, keyboard on Memory with the pinned Save.
- UI weak-spot pass (2026-09-30). Streaming: `StreamRevealPacing` (new) paces the reveal off an EMA of the arrival rate with a small lag behind the buffer that fades out after 150-450 ms without new text, so slow streams no longer drain, stop and lurch; the animator idles 250 ms instead of stopping; word snap only on big backlogs or finishing; fade 220 ms; no one-char first paint. Icons: ~50 legacy Material (viewport 960) icons redrawn as 24dp round strokes in place (file names kept), `ic_licenses` new, 30 unused drawables deleted (brand marks kept, `ModelBrandsTest` needs 30+). Settings rows share one text edge and divider inset; LAN row uses `ic_local_network`; Controls grid packs visible tiles (`reflowControlTiles`) and hides New chat instead of ghosting it. RP: `AvatarPicker` samples big photos properly and recycles; Memory/Voice drafts survive rotation; RP pages pad for the IME; wallpaper and panel avatar decode off main; RP bubble binds skip unchanged layout params; glass press glow caches its shader; empty-home copy points at the characters button. Code home badge is 13sp translucent under a two-line title. Full suite and `assembleDev` pass. Phone: slow-stream feel (try a slow model or `DemoModel.pace` high), IME on RP pages, crop on a 12MP photo, icon weight next to the composer's filled-ring icons.
- Persona tile: the portrait was drawn through the base tint's alpha (washed out); paint is now opaque before the shader. The tile shows no name any more. Panel header avatar uses centerCrop under the frame's oval outline (a circular `RoundedBitmapDrawable` squashed non-square photos).
- Persona off switch: pref `rp_persona_enabled` (`isRpPersonaEnabled`, `activeRpPersona`, `activeRpPersonaName`); prompts, the `{{user}}` macro, auto-memory and the tile use the active getters, the editor keeps the raw ones. Switch card shows once a persona or preset exists; Save turns it back on. Hub row says Off.
- `AvatarPicker` (Photos / Gallery or other app / Files, then `AvatarCropView` pan-zoom in a full-screen dialog) replaces the bare `OpenDocument` in the persona and character editors. It hands back a 512px square JPEG in the cache; the editors' own save paths store it. Tests: `AvatarAndPersonaTest`.
- End-of-stream pause (third attempt): `ChatAdapter.prepareFinal` parses the finished reply and precomputes its text layout (`PrecomputedTextCompat`, skipped for tables and images) off the main thread; `swapFinal` waits for it instead of parsing on main; `updateLastMessage` no longer drops the cache when the message is unchanged (that late no-op update was the likely reason the earlier fixes did not hold); Markwon's `textSetter` uses the precomputed layout when the view's params match. That was not the cause: the pause was the deliberate 340 ms fade wait in `onCaughtUp` before the swap. The swap now posts immediately (last words may snap out of their fade). Confirmed fixed on the phone.

## 3.0.0
Version 3.0.0 (versionCode 30000, derived from `appVersionMajor/Minor/Patch`) is on `main` (ff of `dev`). No release APK
yet: the signing key does not exist. The owner runs `scripts/make-release-key.sh` once on their machine, commits the
fingerprint to `docs/release-cert.sha256`, then `scripts/release.sh` (see `docs/RELEASING.md`), tags `v3.0.0`, attaches
the APK. `.github/workflows/release.yml` can do the same from repo secrets (untested). README, AGENTS and the changelog
were reworked; the 12 showcase shots in `screenshots/` (8 in fastlane) were re-rendered from the tests, History seeded
with markdown chat names. Phone still has to check: the swipe race fix (fast Chat/RP/Code swipes), the list-to-chat slide,
the reply menu placement, scroll-to-bottom, markdown chat names, then install the release over a previous one and open an old chat.


## One avatar placeholder
`ic_avatar_placeholder` (flat head and shoulders, `xai_mute`, clipped to a circle, drawn full-size over the gray frame) is the only no-photo, no-name portrait: persona screen, character editor, empty character library. `RpTileArt.persona` draws the same proportions by hand. Named people keep the initial. The test seed avatar is flat too (no gradient).

## Persona screen
`RpPersonaFragment` is now: a portrait you can tap to pick a photo (camera badge, Change/Remove like the character editor; files in `rp_persona_avatars/`, never reused names, pruned on save/delete; pref `rp_persona_photo`, `RpPersonaPreset.photo`; the panel's Persona tile draws it; the camera badge `rp_bg_badge` is a flat `panel_tile_on` dot, no glass, in both persona and character editors, user call), a Name field plus About field, then Your personas as tappable rows (initial, name, first line, check on the one matching the fields, trash to delete) and a New persona row. Tap loads a persona into the fields; Save stores it and upserts it into the list by name (cap 12). The spinner and "Save current as preset" dialog are gone. Name is its own pref (`rp_persona_name`, `saveRpPersonaName`); `getRpPersonaName` falls back to the old preset match when it was never set. The list section hides when nothing is saved. `rpPersonaSwitchesWithOneTap` and `rp_persona_dark` cover it; full suite passes.

## Panel History tile
Panel order: History, Memory, Lore / Edit, Voice, Persona / Wallpaper, Layout, Style. Lore is an open book (written pages on a cover, ribbon), Style is "Aa". History (`RpTileArt.Kind.HISTORY`, date pills) opens `RpChatHistoryFragment`: full-screen page with a portrait header, chats grouped Today/Yesterday/This week/Earlier as cards (time, last line, message count, "Open now" on the current one) and a New chat button; the pick goes back to `ChatFragment.onRpHistoryPicked` as a fragment result. No delete on that page yet. Tile art is one flat palette (`BASE/LOW/MID/HI`, no gradients); Layout tile has no state line (TalkBack still reads it via `Tile.spoken`). `rpPanelHistoryDark` covers it; full suite passes. Phone: open History from the panel and switch chats.

## RP list top-left is Settings
On the characters list the top-left button is a gear (`ic_gear`) that opens app Settings; it no longer opens the History panel, which is Chat's. Inside an RP chat it stays the back chevron; Chat and Code keep the menu icon and History. RP's own settings stay in the character library on the right. `rpHomeDark` covers it; checked on the A25.

## Panel tiles, second pass
Tiles are square (card measures height = width) and `RpTileArt` fills the whole card, clipped by it, so drawings sit low and run off an edge like the owner's reference: stepped memory blocks, silver play disc, layout mini chat, wallpaper frame off the bottom, ringed persona, app-icon squircle for Style, book, pencil off the corner, bubble with plus. The sheet has no edge line (`panel_edge` removed), draws under the nav bar and pads itself, and turns off the nav contrast scrim. Full suite passes; dev build checked on the A25.

## RP home and panel pass
Roleplay opens on a characters list (every character; mid-story ones first, the rest by name; tap starts a chat). Roleplay has no History: the panel's History tile is gone, the left-edge drawer swipe is off in RP, and the top-left button is a back chevron inside a chat (the app menu on the list). Top-right on the list opens the character library. Swiping Chat to Roleplay now slides the list with the pages (`rpHome` is in `allModePages`) and lands where Roleplay was left (`rpResumeAtHome`). Panel is a uniform 3x3 (Memory, Voice, Layout, Wallpaper, Persona, Style, Lore, Edit, New chat). Full suite passes; dev build installed on the A25 and the resume swipe and panel checked there. Phone still has to check: the mid-swipe slide of the list, and the panel tile feel.

Follow-up: panel tiles are drawn pictures (`RpTileArt`: memory pills, play disc, mini chat in the chosen layout, wallpaper or empty frame with a plus, persona initial, sliders, book, card with pencil, bubble with plus) under the name and a one-line state. The header's Switch button is gone. In RP the composer's sliders button is the character menu (`ic_rp_scene`, same as tapping the speaker line); the old controls card is a "Controls" row in the RP + menu.

# Handoff (2026-09-28)

## RP redesign pass (latest)
Dim crimson `delete_action`; `MessageMenu` replaces the reply ⋮ popover; RP home chats list (`RpChatsHome`, `RpChatSummaries`); character panel opens from the reply speaker line (composer pill hidden in RP); solid character panel; Continue is a hidden turn that extends the last reply in place (`continuationBase`, `RpContinuation`, adapter `continuingFrom` seeds the reveal). Full suite passed (485 tests). Phone still has to check: menu/chip feel, home swipe from Ask, Continue seam and fade, panel over a photo background.

Read `CLAUDE.md`, then `AGENTS.md` and `docs/backlog.md`. Branch `dev`.

## Codebase pass (2026-09-28, stopped)
Same-job copies in the chat path were folded. The three chat files stayed one file each. Fast unit tests passed (`testDebugUnitTest -Pfast --offline`). Not a release build, and the screenshot suite was not re-run.

- One SSE reader and one non-stream delivery. Sampling is `ChatRequest.withSampling()`. Citations stay on a tool-call reply. A fatal finish reason returns before image download.
- OpenAI-compatible LAN model lists share `fetchOpenAiModelList`. Ollama stays separate.
- Send and resend share the endpoint choice and the network turn. Read and open share one workspace lookup. Text and image downloads share one MediaStore write each.
- An old OpenRouter cache with no reasoning flags refetches once (`open_router_reasoning_migrated`). A later list whose first model is not reasoning stays.
- Dead code removed along the way: old EPUB writer, unused Brave search, disabled speech-to-text leftovers, unused prefs, and the one-line stream wrappers.

`ChatFragment`, `ChatViewModel`, and `ChatToolRuntime` are still long. Shrinking them further means a split. `ChatStreamHost` and `ChatToolHost` still forward one-line calls; that is the boundary of the existing split.

## Previous handoff (2026-09-27)

The full suite (426 tests) passed at b9789d9. Dev APK `GradatiON-dev-b9789d9.apk` was sent to the user.

## Done this session
- K1: Code transcript tool calls are single quiet lines. The session menu toggles Normal/Thinking
  view (`CodeStore.showThinking`, `CodeTranscriptAdapter.verbose`).
- R1: `RpPromptEngine` got per-character Memory (`SharedPreferencesHelper.getRpMemory`),
  `{{char}}`/`{{user}}` macros (the persona preset name is the user's name), scene-craft rules,
  and example dialogs on their own lines.
- R3: an empty RP composer turns send into Continue (`ChatViewModel.continueRpStory`, a "…" user
  beat plus `CONTINUE_DIRECTION`). The character pill opens `RpCharacterPanel`: titled glass cards
  (Memory, History, Persona, Style, Lore, Edit), with New chat and Switch in the header.
- P1: new `screenshots/` and fastlane shots, plus rewrites of README, `DESIGN.md` (the Grok token
  dump and `SHELL.md` are gone, still in history) and the store descriptions. `AGENTS.md` is new.

## Next
- Lorebooks match the scene (`RpLore`). Text above the first `[keys: …]` line is always included. A block under that line is included only when the recent chat, the character's name, or the scenario mentions a key. A character can pin its own book from the Lore card.
- Drop order: history goes first. Once it no longer fits, a long card keeps its first 4,000 characters (`RpApiMemory.definitionCap`).
- Memory is the note you write and is not rewritten. Facts are a separate per-chat note (you, the character, and other people). The RP setting turns Facts off. A new chat asks to carry them or start fresh. Example lines use a stand-in name, not yours. `RpAutoMemoryTest` and `RpPromptEngineTest` passed.
- RP auto memory is done: after a reply, once the chat nears the API window (or 60 messages when
  memory is "All"), a quiet non-streamed call (`LlmService.completeOnce`) rewrites the character's
  Memory, at most every 6 messages. Switch in RP settings. The demo model answers it too. Voice/Layout/Wallpaper cards are done (RpVoiceDialog, ChatAdapter.rpLayout,
  AmbientBackgroundView.photoSlot with BackgroundPhoto slots "char_<id>").
- The old scroll-progress bar (the full-width line under the tabs) is off by default and fades
  when idle if someone turns it on.
- The phone still needs to check: Continue feel, the panel's blur and lens, the Thinking toggle, and
  all motion.

## UI clip pass (2026-09-27, fresh screenshots, not the old checklist)
Clipped labels, verified with the screenshot tests that cover each screen:
- RP settings Facts switch wrapped so "Your Memory note is left alone." is fully visible.
- Add-machine dialog wraps agent pills (Grok Build, Cursor Agent, Pi were off the card) and shows the
  full bridge example `wss://studio.tailnet.ts.net:7878/v1` under the address field.
- Code settings Demo machine row shows "nothing leaves the phone."
- Lorebook editor shows "Always-on lore, then [keys: word, phrase] blocks" under the field. It was a
  one-line hint cut at "phra…", then a helper line the text box covered.
`assembleDev` succeeded. The minified APK is `app/build/outputs/apk/dev/app-dev.apk`.
Phone still has to check motion, glass blur, and the Thinking toggle.

## UI bug pass (2026-09-27)
UI audit + fixes (112a867..27bf705): glass Snackbars (theme inverse colors), PDF Snackbar crash on a
recycled row, Markdown viewer follows the palette, shimmer pauses offscreen, shared Coil loader,
masked API-key fields, one-shot system message pick, visible checkbox checks, failures raise
GlassNotice (toasts stay silent), Code session edge to edge, 44dp hit areas (`TouchTargets`), glass
settings cards, strings moved to resources. 443 tests pass. `rpAutoMemoryUpdatesAfterReply` was stale
after the Facts split; it now checks Facts (and that Memory is untouched), and DemoModel answers the
"fact notes" prompt. Skipped: HTML/PDF export colors, GlassNotice under dialog dims, CodeHostDialog 36dp pill.
Phone: touch edges of send/mic, Code session insets + IME, Snackbar look, settings cards on a photo bg.

## User bug list (2026-09-27, evening)
All 19 items from the owner's list, 452 tests pass, `assembleDev` built.
- History panel: the chat is pinned to the panel's edge (`historyChatOffset`), not a 0.25 parallax.
  The parallax showed both screens' look-alike chrome at once ("the UI doubles").
- Mode pager: a cancelled swipe left the chat pages a page off screen (page animators ended after
  the reset); `restModePages` cancels them first. Swipes can't start on the bottom bar band
  (`bottomBarTop`, includes Code's composer).
- Tab underline: `BotModelPickerFragment` used `replace` for LAN/OpenRouter, which rebuilt the chat
  view; the new view kept the old underline target and sat at x=0. Both fixed.
- Roleplay/Code switches apply at once: `ChatFragment.watchModeSwitches` (prefs listeners,
  `CodeStore.addEnabledListener`). Settings opened from history never hid the chat.
- Controls panel is a bottom sheet now (moved into `rootLayout` above the composer, dim over all).
- `PickerPopover`: second tap on its control folds it (`isOpenOn`), it follows its edge while the
  keyboard drops (`refit`), and modal cards frost what's behind (`BackdropBlur`). The four list
  PopupWindows blur behind their window (`BackdropBlur.behind`).
- Messages: new `ic_msg_*` stroke set, bare user action row, thinking header without a chip
  (thoughts hang off a hairline), reply actions hidden while streaming (`ChatAdapter.replyInFlight`),
  code card header row with a Copy chip that has an icon and turns into "Copied".
- Code: gear on Code home removed (top-left opens the same screen). Approval modes have icons
  (`CodeComposer.permissionIcon`) in the popover, the pill and Code settings.
- Voice: the mic check no longer swells; `VoiceWaveView` runs ~30fps while listening and glides.
- Motion pass: gesture settles carry the release velocity (`Motion.Fling`), shared per group of
  layers. Mode pager, history open/close/cancel (chat no longer drifts off the panel edge on
  cancel), sheet drag-back and Code session swipe-back use it. Swipe commit is projection
  based with a flick-back cancel. Toggle pill spring-follows, groove fill follows the pill.
  Phone: feel of all of these; the pager's first-frame snapshot may still hitch on old phones.
- Switches: every screen is a SwitchCompat (MaterialSwitch sized differently). Redesigned after
  iOS 26 (the owner picked "clear lens" from five mockups): 60x28 groove, 36x24 clear pill
  that redraws the groove magnified inside itself (the track clips the pill out so fills don't
  stack). It swells and magnifies harder while held, dragged or sliding (the thumb watches its
  own bounds move, since SwitchCompat cancels pressed on drag). Geometry lives in the track's
  side padding (`GlassSwitchTrackDrawable.getPadding`).
- Photo background blur is about 2.4x softer.
Phone: every motion above, the Controls sheet under the nav bar, blur cost on an older phone.
