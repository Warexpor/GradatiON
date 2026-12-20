package io.github.stardomains3.oxproxion

import android.app.Application
import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.HardwareRenderer
import android.graphics.PixelFormat
import android.graphics.RenderNode
import android.hardware.HardwareBuffer
import android.media.ImageReader
import android.os.Looper
import android.provider.Settings
import android.view.View
import androidx.core.view.isVisible
import android.widget.PopupWindow
import android.widget.TextView
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModelProvider
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File


/**
 * Chat, History, Settings, dialogs and backgrounds, rendered to PNGs.
 * Run: ./gradlew :app:testDebugUnitTest --tests '*ScreenshotTest*'
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = ScreenshotApp::class, sdk = [35], qualifiers = DARK)
class ScreenshotTest : ScreenshotHarness() {

    // ---- Chat ----

    @Test fun chatEmptyDark() = withChat { a, _ -> snap(root(a), "chat_empty_dark") }

    /** The empty-chat mark is liquid glass (AGSL) on API 33+: three moments of its motion, close up. */
    @Test fun chatEmptyLiquidMarkDark() = withChat { a, _ ->
        val mark = a.findViewById<LiquidMarkView>(R.id.centerWatermarkIcon)
        listOf(2.4f, 6.1f, 9.8f).forEachIndexed { i, t ->
            mark.animTime = t
            snap(mark, "chat_empty_mark_${i + 1}_dark")
        }
        org.junit.Assert.assertTrue("the mark draws through the liquid shader", mark.isLiquid)
    }

    /**
     * A page swipe snapshots the chat onto a software canvas. The mark has to stay liquid there;
     * the flat vector is only the Plain setting.
     */
    @Test fun chatEmptyMarkStaysLiquidOnSoftwareCanvas() = withChat { a, _ ->
        val mark = a.findViewById<LiquidMarkView>(R.id.centerWatermarkIcon)
        mark.animTime = 6.1f
        // Cache must be built off the draw path (HardwareRenderer mid-draw crashes on device).
        val refresh = LiquidMarkView::class.java.getDeclaredMethod("refreshLastFrame").apply {
            isAccessible = true
        }
        refresh.invoke(mark)
        val soft = Bitmap.createBitmap(mark.width, mark.height, Bitmap.Config.ARGB_8888)
        mark.draw(Canvas(soft))
        org.junit.Assert.assertTrue("software snapshot keeps the liquid frame", opaqueSpread(soft) > 20)
        mark.markStyle = LiquidMarkView.MarkStyle.PLAIN
        val plain = Bitmap.createBitmap(mark.width, mark.height, Bitmap.Config.ARGB_8888)
        mark.draw(Canvas(plain))
        org.junit.Assert.assertTrue("plain is the flat vector", opaqueSpread(plain) < 12)

        mark.markStyle = LiquidMarkView.MarkStyle.OFF
        org.junit.Assert.assertEquals(View.GONE, mark.visibility)
    }

    @Test fun chatMarkSetting() = withChat { a, _ ->
        openSettingsRow(a, R.id.settingsRowAppearance)
        a.findViewById<View>(R.id.chatMarkOff).performClick(); idle()
        org.junit.Assert.assertEquals(SharedPreferencesHelper.CHAT_MARK_OFF, SharedPreferencesHelper(a).getChatMarkStyle())
        a.supportFragmentManager.popBackStackImmediate(); a.supportFragmentManager.popBackStackImmediate(); idle()
        val mark = a.findViewById<LiquidMarkView>(R.id.centerWatermarkIcon)
        org.junit.Assert.assertEquals(View.GONE, mark.visibility)

        openSettingsRow(a, R.id.settingsRowAppearance)
        a.findViewById<View>(R.id.chatMarkPlain).performClick(); idle()
        a.supportFragmentManager.popBackStackImmediate(); a.supportFragmentManager.popBackStackImmediate(); idle()
        org.junit.Assert.assertEquals(View.VISIBLE, mark.visibility)
        org.junit.Assert.assertEquals(LiquidMarkView.MarkStyle.PLAIN, mark.markStyle)

        openSettingsRow(a, R.id.settingsRowAppearance)
        a.findViewById<View>(R.id.chatMarkLiquid).performClick(); idle()
        a.supportFragmentManager.popBackStackImmediate(); a.supportFragmentManager.popBackStackImmediate(); idle()
        org.junit.Assert.assertEquals(LiquidMarkView.MarkStyle.LIQUID, mark.markStyle)
        org.junit.Assert.assertEquals(View.VISIBLE, mark.visibility)
    }

    @Test fun chatConversationDark() = withChat { a, _ ->
        seedConversation(a); idle(); snap(root(a), "chat_conversation_dark")
    }

    /** A long message you sent folds, with Show more under the bubble. */
    @Test fun userMessageFoldDark() = withChat { a, _ ->
        val vm = ViewModelProvider(a)[ChatViewModel::class.java]
        val f = ChatViewModel::class.java.getDeclaredField("_chatMessages").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val live = f.get(vm) as MutableLiveData<List<FlexibleMessage>>
        val long = (1..8).joinToString("\n") { "line $it stays in the message you sent" }
        live.value = listOf(FlexibleMessage("user", JsonPrimitive(long)))
        idle()
        val expand = a.findViewById<TextView>(R.id.collapseToggleButton)
        org.junit.Assert.assertEquals(View.VISIBLE, expand.visibility)
        org.junit.Assert.assertEquals(a.getString(R.string.cd_show_more), expand.text.toString())
        snap(root(a), "user_message_fold_dark")
    }

    /**
     * Edit cuts the turn out and says so on the composer. Cancel puts the turn back and
     * restores the line that was already in the field.
     */
    @Test fun chatEditingDark() = withChat { a, _ ->
        seedConversation(a); idle()
        val field = a.findViewById<android.widget.EditText>(R.id.chatEditText)
        field.setText("still thinking")
        idle()
        val rv = a.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.chatRecyclerView)
        val row = rv.findViewHolderForAdapterPosition(2)!!.itemView
        row.findViewById<View>(R.id.editButton).performClick()
        idle()
        val banner = a.findViewById<View>(R.id.composerEditBanner)
        val cancel = a.findViewById<android.widget.TextView>(R.id.composerEditCancel)
        val d = a.resources.displayMetrics.density
        org.junit.Assert.assertEquals(View.VISIBLE, banner.visibility)
        org.junit.Assert.assertEquals(a.getString(R.string.chat_editing), a.findViewById<android.widget.TextView>(R.id.composerEditLabel).text.toString())
        org.junit.Assert.assertEquals(a.getString(R.string.action_cancel), cancel.text.toString())
        org.junit.Assert.assertTrue(cancel.textSize / d >= 13f)
        org.junit.Assert.assertTrue(cancel.layoutParams.height >= (44 * d).toInt() - 1)
        org.junit.Assert.assertEquals("Nice. And why divide by √d?", field.text.toString())
        org.junit.Assert.assertEquals(2, rv.adapter!!.itemCount)
        snap(root(a), "chat_editing_dark")
        cancel.performClick()
        idle()
        org.junit.Assert.assertEquals(View.GONE, banner.visibility)
        org.junit.Assert.assertEquals("still thinking", field.text.toString())
        org.junit.Assert.assertEquals(3, rv.adapter!!.itemCount)
    }

    /** A sent photo keeps its shape inside the bubble, and the composer chip can send with no text. */
    @Test fun chatPhotoDark() = withChat { a, chat ->
        val d = a.resources.displayMetrics.density
        val vm = ViewModelProvider(a)[ChatViewModel::class.java]
        val f = ChatViewModel::class.java.getDeclaredField("_chatMessages").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val live = f.get(vm) as MutableLiveData<List<FlexibleMessage>>
        // A real file: a missing one with no stored JPEG drops the frame once the load fails.
        val photo = java.io.File(a.cacheDir, "chat_photo_test.jpg")
        photo.outputStream().use {
            android.graphics.Bitmap.createBitmap(60, 100, android.graphics.Bitmap.Config.ARGB_8888)
                .compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, it)
        }
        live.value = listOf(
            FlexibleMessage("user", JsonPrimitive("The north window, this morning."), imageUri = android.net.Uri.fromFile(photo).toString())
        )
        idle()
        val rv = a.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.chatRecyclerView)
        val row = rv.findViewHolderForAdapterPosition(0)!!.itemView
        val image = row.findViewById<android.widget.ImageView>(R.id.userImageView)
        val text = row.findViewById<android.widget.TextView>(R.id.messageTextView)
        val container = row.findViewById<View>(R.id.messageContainer)
        org.junit.Assert.assertEquals(View.VISIBLE, image.visibility)
        org.junit.Assert.assertEquals((4 * d).toInt(), container.paddingTop)
        org.junit.Assert.assertEquals((12 * d).toInt(), text.paddingStart)
        val portrait = android.graphics.Bitmap.createBitmap(600, 1000, android.graphics.Bitmap.Config.ARGB_8888)
        portrait.eraseColor(android.graphics.Color.rgb(58, 58, 58))
        android.graphics.Canvas(portrait).drawRect(
            80f, 140f, 520f, 860f,
            android.graphics.Paint().apply { color = android.graphics.Color.rgb(96, 96, 96) }
        )
        val (iw, ih) = ChatPhoto.frame(portrait.width, portrait.height, (240 * d).toInt(), (300 * d).toInt())
        image.layoutParams.width = iw
        image.layoutParams.height = ih
        image.setImageBitmap(portrait)
        text.maxWidth = maxOf(iw, (160 * d).toInt())

        val wide = android.graphics.Bitmap.createBitmap(320, 180, android.graphics.Bitmap.Config.ARGB_8888)
        wide.eraseColor(android.graphics.Color.rgb(90, 90, 90))
        val max = (156 * d).toInt()
        val (pw, ph) = ChatPhoto.frame(wide.width, wide.height, max, max, (64 * d).toInt())
        val preview = a.findViewById<android.widget.ImageView>(R.id.previewImageView)
        preview.layoutParams.width = pw
        preview.layoutParams.height = ph
        preview.setImageBitmap(wide)
        a.findViewById<View>(R.id.attachmentPreviewContainer).visibility = View.VISIBLE
        ChatFragment::class.java.getDeclaredField("selectedImageBytes").apply { isAccessible = true }
            .set(chat, byteArrayOf(1, 2, 3))
        ChatFragment::class.java.getDeclaredMethod("updateSendButtonChrome").apply { isAccessible = true }
            .invoke(chat)
        org.junit.Assert.assertTrue(a.findViewById<View>(R.id.sendChatButton).isEnabled)
        val remove = a.findViewById<View>(R.id.removeAttachmentButton)
        org.junit.Assert.assertTrue(remove.layoutParams.width >= (44 * d).toInt() - 1)
        idle()
        snap(root(a), "chat_photo_dark")
    }

    /** Android 12: code cards must not call API 34-only text layout methods. */
    @Test @Config(sdk = [31])
    fun chatConversationApi31() = withChat { a, _ ->
        seedConversation(a); idle(); snap(root(a), "chat_conversation_api31")
    }

    @Test fun chatGlassDark() = withChat { a, _ -> scrolledUnderGlass(a, "chat_glass_dark") }

    @Test @Config(qualifiers = LIGHT)
    fun chatGlassLight() = withChat { a, _ -> scrolledUnderGlass(a, "chat_glass_light") }

    @Test fun chatStreamingDark() = withChat { a, _ -> streamInto(a, "chat_streaming_dark") }

    @Test fun controlsPanelDark() = withChat { a, _ ->
        a.findViewById<View>(R.id.controlsButton).performClick(); idle()
        // A card floating above the composer, lined up with it; never covering it.
        val sheet = a.findViewById<View>(R.id.headerContainer)
        val composer = a.findViewById<View>(R.id.chatInputContainer)
        val s = IntArray(2).also { sheet.getLocationInWindow(it) }
        val c = IntArray(2).also { composer.getLocationInWindow(it) }
        org.junit.Assert.assertTrue("card must end above the composer", s[1] + sheet.height <= c[1])
        org.junit.Assert.assertEquals(c[0], s[0])
        org.junit.Assert.assertEquals(composer.width, sheet.width)
        snap(root(a), "controls_panel_dark")
    }

    @Test fun controlsPanelMoreDark() = withChat { a, _ ->
        a.findViewById<View>(R.id.controlsButton).performClick(); idle()
        a.findViewById<View>(R.id.controlsMoreRow).performClick(); idle()
        org.junit.Assert.assertTrue(a.findViewById<View>(R.id.buttonsContainer).isShown)
        snap(root(a), "controls_panel_more_dark")
    }

    @Test fun controlsPanelEffortPicksReasoning() = withChat { a, _ ->
        a.findViewById<View>(R.id.controlsButton).performClick(); idle()
        a.findViewById<View>(R.id.effortHigh).performClick(); idle()
        val prefs = SharedPreferencesHelper(a)
        org.junit.Assert.assertEquals("high", prefs.getReasoningEffort())
        org.junit.Assert.assertTrue(prefs.getAdvancedReasoningEnabled())
        val group = a.findViewById<GlassSegmentedGroup>(R.id.controlsEffortGroup)
        org.junit.Assert.assertEquals(R.id.effortHigh, group.checkedButtonId)
        a.findViewById<View>(R.id.effortOff).performClick(); idle()
        org.junit.Assert.assertEquals(R.id.effortOff, group.checkedButtonId)
        a.findViewById<View>(R.id.effortAuto).performClick(); idle()
        org.junit.Assert.assertEquals(R.id.effortAuto, group.checkedButtonId)
        org.junit.Assert.assertFalse(prefs.getAdvancedReasoningEnabled())
    }

    @Test fun attachMenuDark() = withChat { a, _ ->
        a.findViewById<View>(R.id.menuButton).performClick(); idle()
        snap(root(a), "attach_menu_dark")
    }

    @Test fun historyDraftDark() {
        try {
            withChat { a, _ ->
                seedHistory()
                val target = runBlocking {
                    db.chatDao().getAllSessionsOnce().first { it.title.contains("attention") }
                }
                SharedPreferencesHelper(a).saveAskComposerDrafts(
                    ComposerDrafts.remember(emptyMap(), target.id, "still writing the question")
                )
                a.findViewById<View>(R.id.openSavedChatsButton).performClick(); idle()
                val list = a.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.savedChatsRecyclerView)
                var row: View? = null
                for (i in 0 until (list.adapter?.itemCount ?: 0)) {
                    val item = list.findViewHolderForAdapterPosition(i)?.itemView ?: continue
                    val title = item.findViewById<android.widget.TextView>(R.id.savedChatTitle)?.text?.toString().orEmpty()
                    if (title.contains("attention")) {
                        row = item
                        break
                    }
                }
                val preview = row?.findViewById<android.widget.TextView>(R.id.savedChatPreview)
                org.junit.Assert.assertEquals(
                    a.getString(R.string.history_preview_draft, "still writing the question"),
                    preview?.text?.toString(),
                )
                snap(root(a), "history_draft_dark")
                row!!.performLongClick(); idle()
                val discard = ShadowDialog.getLatestDialog()?.findViewById<View>(R.id.menu_discard_draft)
                org.junit.Assert.assertEquals(View.VISIBLE, discard?.visibility)
                snapDialog(a, "history_draft_options_dark")
            }
        } finally {
            // The next test seeds a fresh database. A session id or draft left here would
            // attach to those new rows and scroll History off the top.
            val ctx = ApplicationProvider.getApplicationContext<Application>()
            SharedPreferencesHelper(ctx).saveAskComposerDrafts(emptyMap())
            SharedPreferencesHelper(ctx).saveComposerDraft(ChatMode.ASK, "")
            SharedPreferencesHelper(ctx).saveRpDraftSessionId(ChatMode.ASK, null)
        }
    }

    /** New Chat from a saved thread parks its unsent line on that thread, even though the
     *  switch itself now lands asynchronously (a synchronous wipe used to blank it). */
    @Test fun newChatKeepsTheSavedThreadsDraft() {
        try {
            withChat { a, _ ->
                seedHistory()
                val target = kotlinx.coroutines.runBlocking {
                    db.chatDao().getAllSessionsOnce().first { it.title.contains("attention") }
                }
                val vm = ViewModelProvider(a)[ChatViewModel::class.java]
                vm.loadChat(target.id); settle()
                val input = a.findViewById<android.widget.EditText>(R.id.chatEditText)
                input.setText("unsent line for this thread"); idle()
                a.findViewById<View>(R.id.resetChatButton).performClick(); settle()
                val drafts = SharedPreferencesHelper(a).getAskComposerDrafts()
                org.junit.Assert.assertEquals(
                    "unsent line for this thread", ComposerDrafts.text(drafts, target.id),
                )
                vm.loadChat(target.id); settle()
                org.junit.Assert.assertEquals("unsent line for this thread", input.text.toString())
            }
        } finally {
            val ctx = ApplicationProvider.getApplicationContext<Application>()
            SharedPreferencesHelper(ctx).saveAskComposerDrafts(emptyMap())
            SharedPreferencesHelper(ctx).saveComposerDraft(ChatMode.ASK, "")
            SharedPreferencesHelper(ctx).saveRpDraftSessionId(ChatMode.ASK, null)
        }
    }

    @Test fun historyDark() = withChat { a, _ ->
        seedHistory()
        a.findViewById<View>(R.id.openSavedChatsButton).performClick(); settle()
        val list = a.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.savedChatsRecyclerView)
        val header = list.findViewHolderForAdapterPosition(0)?.itemView
            ?.findViewById<android.widget.TextView>(R.id.historySectionHeader)
        org.junit.Assert.assertEquals(a.getString(R.string.history_section_today), header?.text?.toString())
        val preview = list.findViewHolderForAdapterPosition(1)?.itemView
            ?.findViewById<android.widget.TextView>(R.id.savedChatPreview)
        org.junit.Assert.assertEquals("Attention maps the query to the keys.", preview?.text?.toString())
        snap(root(a), "history_dark")
    }

    /** The press swell must not be sliced by the padded row it sits in (it lost its top and bottom). */
    @Test fun pressedGlassButtonIsNotClipped() = withChat { a, _ ->
        a.findViewById<View>(R.id.openSavedChatsButton).performClick(); idle()
        val button = a.findViewById<View>(R.id.historySettingsButton)
        val bar = a.findViewById<android.view.ViewGroup>(R.id.historyBottomBar)
        org.junit.Assert.assertTrue(bar.clipToPadding)
        button.isPressed = true
        org.junit.Assert.assertFalse("row opens its padding for the swell", bar.clipToPadding)
        org.junit.Assert.assertTrue("room already fits, so the clip stops there", (bar.parent as android.view.ViewGroup).clipChildren)
        button.isPressed = false
    }

    @Test fun historyOptionsSheetDark() = withChat { a, _ ->
        seedHistory()
        a.findViewById<View>(R.id.openSavedChatsButton).performClick(); idle()
        val list = a.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.savedChatsRecyclerView)
        // History reads the database on its own thread; a busy run needs more than one idle.
        waitFor(5000) { list.findViewHolderForAdapterPosition(firstSessionRow(list))?.itemView?.findViewById<View>(R.id.iconEditt) != null }
        list.findViewHolderForAdapterPosition(firstSessionRow(list))!!.itemView.performLongClick(); idle()
        snapDialog(a, "history_options_dark")
    }

    @Test fun modelPickerDark() = withChat { a, _ ->
        a.findViewById<View>(R.id.modelNameTextView).performClick(); idle()
        snap(root(a), "model_picker_dark")
    }

    // ---- Settings ----

    @Test fun settingsDark() = withChat { a, _ ->
        a.findViewById<View>(R.id.settingsButton).performClick(); idle()
        snap(root(a), "settings_dark")
    }

    @Test @Config(qualifiers = LIGHT)
    fun settingsLight() = withChat { a, _ ->
        a.findViewById<View>(R.id.settingsButton).performClick(); idle()
        snap(root(a), "settings_light")
    }

    /** Screens with nothing to assert: each must inflate and render. One activity for all of them. */
    @Test fun secondaryScreensDark() = withChat { a, _ ->
        renderEach(a, settleEach = false, screens = listOf(
            "help_dark" to { HelpFragment() },
            "licenses_dark" to { LicenseListFragment() },
            "advanced_reasoning_dark" to { AdvancedReasoningFragment() },
            "lan_models_dark" to { LanModelsFragment() },
            "add_prompt_dark" to { AddEditPromptFragment() },
            "add_system_message_dark" to { AddEditSystemMessageFragment() },
            "preset_edit_dark" to { PresetEditFragment.newInstance(null) },
            "edit_message_dark" to { EditMessageFragment.newInstance(0, "Can you explain how attention works?") },
            "presets_dark" to { PresetsListFragment() },
            "system_messages_dark" to { SystemMessageLibraryFragment() },
            "tools_dark" to { ToolsFragment() },
            "prompts_dark" to { PromptLibraryFragment() },
            "inference_dark" to { InferenceParametersFragment() },
        ))
    }

    @Test fun dialogsDark() = withChat { a, chat ->
        val dialogs: List<Pair<String, () -> Unit>> = listOf(
            "dialog_confirm_dark" to {
                GrokConfirmDialog.show(chat, "Delete conversation?", "This can't be undone.", "Delete", onConfirm = {})
            },
            "dialog_api_dark" to { SaveApiDialogFragment().show(a.supportFragmentManager, "api") },
            "dialog_lan_dark" to { SaveLANDialogFragment().show(a.supportFragmentManager, "lan") },
            "dialog_timeout_dark" to { TimeoutDialogFragment().show(a.supportFragmentManager, "t") },
            "dialog_chat_memory_dark" to { ChatMemoryDialogFragment().show(a.supportFragmentManager, "m") },
            "dialog_brave_dark" to { SaveBraveApiDialogFragment().show(a.supportFragmentManager, "b") },
            "dialog_max_tokens_dark" to { MaxTokensDialogFragment().show(a.supportFragmentManager, "x") },
        )
        for ((name, open) in dialogs) {
            try {
                open(); idle()
                snapDialogCentered(a, name)
                ShadowDialog.getLatestDialog()?.dismiss(); idle()
            } catch (e: Throwable) {
                throw AssertionError("dialog $name failed to render", e)
            }
        }
    }

    /** Settings' own-layout dialogs wrapped their content: the key dialog split Cancel, the timeout one hit the edges. */
    @Test fun settingsDialogsKeepSideInsets() = withChat { a, _ ->
        val d = a.resources.displayMetrics.density
        val expected = minOf(a.resources.displayMetrics.widthPixels - (48 * d).toInt(), (420 * d).toInt())
        val dialogs: List<Pair<String, () -> androidx.fragment.app.DialogFragment>> = listOf(
            "api" to { SaveApiDialogFragment() },
            "brave" to { SaveBraveApiDialogFragment() },
            "lan" to { SaveLANDialogFragment() },
            "max_tokens" to { MaxTokensDialogFragment() },
            "timeout" to { TimeoutDialogFragment() },
        )
        for ((name, make) in dialogs) {
            val f = make()
            f.show(a.supportFragmentManager, name); idle()
            org.junit.Assert.assertEquals("$name card width", expected, f.requireDialog().window!!.attributes.width)
            if (name == "api") {
                val cancel = f.requireView().findViewById<android.widget.TextView>(R.id.button_cancelapi)
                org.junit.Assert.assertEquals("Cancel stays on one line", 1, cancel.lineCount)
            }
            f.dismiss(); idle()
        }
    }

    @Test @Config(qualifiers = LIGHT)
    fun inputDialogLight() = withChat { a, chat ->
        GrokInputDialog.show(chat, "Rename conversation", "Title", "Transformer attention", "Save", onConfirm = {})
        idle(); snapDialogCentered(a, "dialog_input_light")
    }

    /** Help's in-app links open the app's own screens, and its inline glyphs are drawn in ink. */
    @Test fun helpLinksAndIconsDark() = withChat { a, _ ->
        pushFragment(a, HelpFragment())
        val text = a.findViewById<android.widget.TextView>(R.id.helpContentTextView).text as android.text.Spanned
        val leftover = text.getSpans(0, text.length, android.text.style.URLSpan::class.java)
            .map { it.url }.filter { it.startsWith("action://") || it.startsWith("oxproxion://") }
        org.junit.Assert.assertEquals("in-app links left as plain URLs", emptyList<String>(), leftover)
        for (label in listOf("Re-select folder", "View in app")) {
            val at = text.indexOf(label)
            org.junit.Assert.assertTrue("$label is in help", at >= 0)
            org.junit.Assert.assertTrue("$label is tappable",
                text.getSpans(at, at + label.length, android.text.style.ClickableSpan::class.java).isNotEmpty())
        }
        val ink = a.getColor(R.color.xai_ink) and 0xFFFFFF
        val icons = text.getSpans(0, text.length, android.text.style.ImageSpan::class.java)
        org.junit.Assert.assertTrue("help has inline glyphs", icons.size >= 8)
        for (span in icons) {
            val bmp = android.graphics.Bitmap.createBitmap(span.drawable.bounds.width(), span.drawable.bounds.height(),
                android.graphics.Bitmap.Config.ARGB_8888)
            span.drawable.draw(android.graphics.Canvas(bmp))
            val px = IntArray(bmp.width * bmp.height).also { bmp.getPixels(it, 0, bmp.width, 0, 0, bmp.width, bmp.height) }
            val solid = px.maxByOrNull { it ushr 24 }!!
            org.junit.Assert.assertEquals("glyph drawn in ink", ink, solid and 0xFFFFFF)
        }
        val tv = a.findViewById<android.widget.TextView>(R.id.helpContentTextView)
        val line = tv.layout.getLineForOffset(text.indexOf("Composer"))
        (tv.parent as android.widget.ScrollView).scrollTo(0, tv.layout.getLineTop(line)); idle()
        snap(root(a), "help_composer_dark")
    }

    /** Export used to read History's list before anything loaded it, so it always said there was nothing to save. */
    @Test fun settingsExportOpensSaveDialog() = withChat { a, _ ->
        seedHistory()
        openSettingsRow(a, R.id.settingsRowData)
        a.findViewById<View>(R.id.exportHistoryButton).performClick()
        settle()
        // Launch also asks for permissions, so look through everything that was started.
        val started = generateSequence { shadowOf(a).nextStartedActivityForResult?.intent }.toList()
        val save = started.firstOrNull { it.action == android.content.Intent.ACTION_CREATE_DOCUMENT }
        org.junit.Assert.assertNotNull("export opened no save dialog, only ${started.map { it.action }}", save)
        org.junit.Assert.assertEquals("gradation-chats.json", save!!.getStringExtra(android.content.Intent.EXTRA_TITLE))
    }

    /** The master switch is a toolbar action view; it used to sit flush against the screen edge. */
    @Test fun settingsAdvancedReasoningDark() = withChat { a, _ ->
        pushFragment(a, AdvancedReasoningFragment())
        val toolbar = a.findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.toolbar)
        val toggle = toolbar.menu.findItem(R.id.menu_advanced_toggle).actionView!!
        val include = a.findViewById<View>(R.id.includeSwitch)
        fun trackEnd(v: View) = IntArray(2).also { v.getLocationInWindow(it) }[0] + v.width - v.paddingEnd
        val d = a.resources.displayMetrics.density
        org.junit.Assert.assertEquals("toggle lines up with the switch under it", trackEnd(include).toFloat(), trackEnd(toggle).toFloat(), 2 * d)
        org.junit.Assert.assertEquals(a.getString(R.string.settings_advanced_reasoning), toolbar.title)
        org.junit.Assert.assertFalse("no glass capsule under the switch", toggle.background is GlassDrawable)
        snap(root(a), "settings_advanced_reasoning_dark")
    }

    /** The expanded preset reads like the editor: "Read aloud", not "Convo: On", and only what is on. */
    @Test fun settingsPresetsDark() = withChat { a, _ ->
        SharedPreferencesHelper(a).savePresets(listOf(
            Preset("p1", "Morning brief", "openai/gpt-5", SystemMessage("Summarizer", "Be brief."),
                streaming = true, reasoning = false, conversationMode = true, tools = false, webSearch = true),
            Preset("p2", "Code review", "anthropic/claude-opus-4.1", SystemMessage("Default", ""),
                streaming = false, reasoning = true, conversationMode = false),
        ))
        pushFragment(a, PresetsListFragment())
        val list = a.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.recyclerViewPresets)
        list.findViewHolderForAdapterPosition(0)!!.itemView.findViewById<View>(R.id.iconExpand).performClick(); idle()
        val summary = list.findViewHolderForAdapterPosition(0)!!.itemView.findViewById<android.widget.TextView>(R.id.textPresetSubtitle)
        org.junit.Assert.assertEquals("openai/gpt-5 · Summarizer · Streaming, Read aloud, Web search", summary.text.toString())
        snap(root(a), "settings_presets_dark")
        SharedPreferencesHelper(a).savePresets(emptyList())
    }

    /** Add in the libraries used to replace the whole stack, so Back rebuilt Chat and dropped the draft. */
    @Test fun settingsLibraryAddKeepsTheStack() = withChat { a, chat ->
        val chatView = chat.requireView()
        a.findViewById<android.widget.EditText>(R.id.chatEditText).setText("half-written question")
        val prefs = SharedPreferencesHelper(a)
        data class Library(val row: Int, val add: Int, val list: Int, val shot: String, val saveInEditor: () -> Unit)
        val libraries = listOf(
            Library(R.id.promptsButton, R.id.fab_add_prompt, R.id.prompt_recycler_view, "settings_prompts_after_add_dark") {
                prefs.saveCustomPrompts(prefs.getCustomPrompts() + Prompt("Standup", "Summarize yesterday."))
            },
            Library(R.id.systemMessagesButton, R.id.fab_add_system_message, R.id.system_message_recycler_view, "settings_system_messages_after_add_dark") {
                prefs.saveCustomSystemMessages(prefs.getCustomSystemMessages() + SystemMessage("Terse", "Answer in one line."))
            },
            Library(R.id.presetsButton, R.id.fabAddPreset, R.id.recyclerViewPresets, "settings_presets_after_add_dark") {
                prefs.savePresets(prefs.getPresets() + Preset("p1", "Morning brief", "openai/gpt-5", SystemMessage("Default", ""),
                    streaming = true, reasoning = false, conversationMode = false))
            },
        )
        for (lib in libraries) {
            openSettingsRow(a, R.id.settingsRowAdvanced)
            a.findViewById<View>(lib.row).performClick(); idle()
            val list = a.findViewById<androidx.recyclerview.widget.RecyclerView>(lib.list)
            val before = list.adapter!!.itemCount
            a.findViewById<View>(lib.add).performClick(); idle()
            lib.saveInEditor()
            val fm = a.supportFragmentManager
            fm.popBackStackImmediate(); idle()
            org.junit.Assert.assertEquals("the library shows what the editor saved", before + 1, list.adapter!!.itemCount)
            if (lib.list == R.id.prompt_recycler_view) {
                // Edit sits last, as in System messages and Presets.
                val row = list.getChildAt(0)
                val x = listOf(R.id.copy_button, R.id.expand_icon, R.id.menu_button).map { row.findViewById<View>(it).left }
                org.junit.Assert.assertEquals("copy, expand, edit", x.sorted(), x)
            }
            snap(root(a), lib.shot)
            while (fm.backStackEntryCount > 0) { fm.popBackStackImmediate(); idle() }
            org.junit.Assert.assertSame("Chat kept its view", chatView, chat.view)
            org.junit.Assert.assertEquals("half-written question",
                a.findViewById<android.widget.EditText>(R.id.chatEditText).text.toString())
        }
    }

    /** License rows were the framework's simple_list_item_1: no press state and no dividers. */
    @Test fun settingsLicensesDark() = withChat { a, _ ->
        openSettingsRow(a, R.id.settingsRowData)
        a.findViewById<View>(R.id.licensesButton).performClick(); idle()
        val list = a.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.recyclerView)
        val row = list.getChildAt(0)
        org.junit.Assert.assertNotNull("glass license row", row.findViewById<View>(R.id.licenseName))
        org.junit.Assert.assertTrue("row shows the press wash", row.background is android.graphics.drawable.StateListDrawable)
        snap(root(a), "settings_licenses_dark")
    }

    /** The active system message is checked; it used to be the only row drawn in muted gray. */
    @Test fun settingsSystemMessagesDark() = withChat { a, _ ->
        openSettingsRow(a, R.id.settingsRowAdvanced)
        a.findViewById<View>(R.id.systemMessagesButton).performClick(); idle()
        val list = a.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.system_message_recycler_view)
        fun checked() = (0 until list.childCount).map { list.getChildAt(it) }
            .filter { it.findViewById<View>(R.id.active_check).visibility == View.VISIBLE }
            .map { it.findViewById<android.widget.TextView>(R.id.system_message_title).text.toString() }
        val default = SharedPreferencesHelper(a).getSelectedSystemMessage().title
        org.junit.Assert.assertEquals(listOf(default), checked())
        val ink = a.getColor(R.color.xai_ink)
        for (i in 0 until list.childCount) {
            org.junit.Assert.assertEquals("titles stay ink", ink,
                list.getChildAt(i).findViewById<android.widget.TextView>(R.id.system_message_title).currentTextColor)
        }
        snap(root(a), "settings_system_messages_dark")
        val other = (0 until list.childCount).map { list.getChildAt(it) }
            .first { it.findViewById<android.widget.TextView>(R.id.system_message_title).text.toString() != default }
        val otherTitle = other.findViewById<android.widget.TextView>(R.id.system_message_title)
        otherTitle.performClick()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(60))
        org.junit.Assert.assertEquals("the check moves before the screen closes", listOf(otherTitle.text.toString()), checked())
    }

    /** Tools rows were flat canvas blocks with gaps; they sit in one settings card and show the press wash. */
    @Test fun settingsToolsDark() = withChat { a, _ ->
        openSettingsRow(a, R.id.settingsRowAdvanced)
        // Chat's Controls panel has its own toolsButton, so look in the Advanced page.
        a.supportFragmentManager.fragments.filterIsInstance<SettingsDetailFragment>().last()
            .requireView().findViewById<View>(R.id.toolsButton).performClick(); idle()
        val container = a.findViewById<android.widget.LinearLayout>(R.id.tools_container)
        org.junit.Assert.assertTrue("rows sit on the settings card", container.background is GlassDrawable)
        org.junit.Assert.assertTrue("tools listed", container.childCount > 5)
        val row = container.getChildAt(0)
        org.junit.Assert.assertTrue("row shows the press wash", row.background is android.graphics.drawable.StateListDrawable)
        snap(root(a), "settings_tools_dark")
    }

    /** Chat memory's only tap target was the value on the right; the label and icon did nothing. */
    @Test fun settingsChatMemoryRowDark() = withChat { a, _ ->
        openSettingsRow(a, R.id.settingsRowAdvanced)
        val page = a.supportFragmentManager.fragments.filterIsInstance<SettingsDetailFragment>().last().requireView()
        val button = page.findViewById<View>(R.id.chatMemoryButton)
        org.junit.Assert.assertEquals("the whole row is the button", (button.parent as View).width, button.width)
        button.performClick(); idle()
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        val list = dialog.listView
        list.performItemClick(list.adapter.getView(3, null, list), 3, list.adapter.getItemId(3)); idle()
        val value = page.findViewById<android.widget.TextView>(R.id.chatMemoryValue)
        org.junit.Assert.assertEquals(ChatMemoryDialogFragment.label(a, 8), value.text.toString())
        org.junit.Assert.assertEquals(
            a.getString(R.string.cd_settings_row_value, a.getString(R.string.settings_chat_memory), value.text),
            button.contentDescription
        )
        snap(root(a), "settings_chat_memory_dark")
    }

    /** Server kinds were checkboxes made exclusive by hand; tapping the checked one left none picked. */
    @Test fun settingsLanServerKindIsOneChoiceDark() = withChat { a, _ ->
        val f = SaveLANDialogFragment()
        f.show(a.supportFragmentManager, "lan"); idle()
        val v = f.requireView()
        val group = v.findViewById<android.widget.RadioGroup>(R.id.lan_provider_group)
        val ollama = v.findViewById<android.widget.RadioButton>(R.id.checkbox_ollama)
        val lmStudio = v.findViewById<android.widget.RadioButton>(R.id.checkbox_lm_studio)
        ollama.performClick(); idle()
        ollama.performClick(); idle()
        org.junit.Assert.assertEquals("tapping the chosen kind keeps it", R.id.checkbox_ollama, group.checkedRadioButtonId)
        lmStudio.performClick(); idle()
        org.junit.Assert.assertEquals(R.id.checkbox_lm_studio, group.checkedRadioButtonId)
        org.junit.Assert.assertFalse(ollama.isChecked)
        snapDialogCentered(a, "settings_lan_dialog_dark")
        f.dismiss(); idle()
    }

    /** The preset editor's dropdowns opened on a flat dark sheet; every other menu is glass. */
    @Test fun settingsPresetDropdownDark() = withChat { a, _ ->
        pushFragment(a, PresetEditFragment.newInstance(null))
        for (id in listOf(R.id.autoCompleteModel, R.id.autoCompleteSystemMessage)) {
            val field = a.findViewById<android.widget.AutoCompleteTextView>(id)
            org.junit.Assert.assertTrue("glass dropdown", field.dropDownBackground is GlassDrawable)
        }
        val field = a.findViewById<android.widget.AutoCompleteTextView>(R.id.autoCompleteSystemMessage)
        field.showDropDown(); idle()
        val popup = android.widget.AutoCompleteTextView::class.java.getDeclaredField("mPopup")
            .apply { isAccessible = true }.get(field) as android.widget.ListPopupWindow
        snap(popup.listView!!.rootView, "settings_preset_dropdown_dark")
    }

    /** Turning Notifications on used to only save the pref, so a refused permission left it silent. */
    @Test fun settingsNotificationsAskForPermission() = withChat { a, _ ->
        org.junit.Assume.assumeTrue(android.os.Build.VERSION.SDK_INT >= 33)
        val prefs = SharedPreferencesHelper(a)
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).denyPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        prefs.saveNotiPreference(false)
        openSettingsRow(a, R.id.settingsRowData)
        val sw = a.findViewById<androidx.appcompat.widget.SwitchCompat>(R.id.notificationsSwitch)
        sw.performClick(); idle()
        org.junit.Assert.assertTrue("asked for the permission",
            shadowOf(a).lastRequestedPermission?.requestedPermissions?.contains(android.Manifest.permission.POST_NOTIFICATIONS) == true)
        org.junit.Assert.assertFalse("not saved before the answer", prefs.getNotiPreference())
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        sw.isChecked = false; idle()
        sw.performClick(); idle()
        org.junit.Assert.assertTrue("granted: saved", prefs.getNotiPreference())
    }

    /** Both toolbar capsules are 40dp, so equal centre distances mean equal margins to the edges. */
    @Test fun settingsLibraryToolbarsAreSymmetric() = withChat { a, _ ->
        val d = a.resources.displayMetrics.density
        val screens: List<Pair<String, () -> androidx.fragment.app.Fragment>> = listOf(
            "prompts" to { PromptLibraryFragment() },
            "system messages" to { SystemMessageLibraryFragment() },
            "add prompt" to { AddEditPromptFragment() },
            "add system message" to { AddEditSystemMessageFragment() },
            "preset editor" to { PresetEditFragment.newInstance(null) },
        )
        for ((name, make) in screens) {
            val f = make()
            pushFragment(a, f)
            val bar = f.requireView().findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar)
            val kids = (0 until bar.childCount).map { bar.getChildAt(it) }
            val nav = kids.first { it is android.widget.ImageButton }
            val menu = kids.first { it is androidx.appcompat.widget.ActionMenuView } as android.view.ViewGroup
            val last = (0 until menu.childCount).map { menu.getChildAt(it) }.last { it.visibility == View.VISIBLE }
            val start = nav.left + nav.width / 2f
            val end = bar.width - (menu.left + last.left + last.width / 2f)
            org.junit.Assert.assertEquals("$name: end capsule as far from the edge as Back", start, end, 1.5f * d)
            a.supportFragmentManager.beginTransaction().remove(f).commitNow(); idle()
        }
    }

    /** Save with a blank message used to do nothing at all; it says why, like the prompt editor. */
    @Test fun settingsSystemMessageEditorExplainsEmptySaveDark() = withChat { a, _ ->
        val f = AddEditSystemMessageFragment()
        pushFragment(a, f)
        val v = f.requireView()
        v.findViewById<android.widget.EditText>(R.id.edit_text_system_message_title).setText("Terse")
        v.findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar).menu
            .performIdentifierAction(R.id.action_save_system_message, 0)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400))
        org.junit.Assert.assertTrue("editor stays open", f.isAdded && !f.isHidden)
        val text = root(a).findViewById<android.widget.TextView>(com.google.android.material.R.id.snackbar_text)
        org.junit.Assert.assertEquals(a.getString(R.string.system_message_empty), text?.text?.toString())
        snap(root(a), "settings_system_message_empty_dark")
    }

    /** Saving a preset whose model was removed used to overwrite its model with "unknown-model". */
    @Test fun settingsPresetKeepsAMissingModelDark() = withChat { a, _ ->
        val prefs = SharedPreferencesHelper(a)
        val gone = Preset("p-gone", "Old favourite", "vendor/retired-model", SystemMessage("Default", ""),
            streaming = true, reasoning = false, conversationMode = false)
        prefs.savePresets(listOf(gone))
        val f = PresetEditFragment.newInstance(gone)
        pushFragment(a, f)
        val v = f.requireView()
        org.junit.Assert.assertEquals(a.getString(R.string.preset_edit_edit_title),
            v.findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar).title)
        org.junit.Assert.assertEquals(a.getString(R.string.preset_model_missing, "vendor/retired-model"),
            v.findViewById<android.widget.TextView>(R.id.autoCompleteModel).text.toString())
        v.findViewById<android.widget.EditText>(R.id.editPresetTitle).setText("Renamed favourite")
        snap(root(a), "settings_preset_missing_model_dark")
        v.findViewById<View>(R.id.buttonSave).performClick(); idle()
        val saved = prefs.getPresets().single()
        org.junit.Assert.assertEquals("Renamed favourite", saved.title)
        org.junit.Assert.assertEquals("vendor/retired-model", saved.modelIdentifier)
        prefs.savePresets(emptyList())
    }

    /** Messages that send you to Settings name the page by the title its row and toolbar show. */
    @Test fun settingsPointersNameRealSections() = withChat { a, _ ->
        val models = "Settings > " + a.getString(R.string.settings_section_models)
        val voice = "Settings > " + a.getString(R.string.settings_section_voice)
        for (id in listOf(R.string.notice_need_key, R.string.notice_need_lan,
                R.string.voice_need_openrouter_key, R.string.voice_need_lan_endpoint)) {
            org.junit.Assert.assertTrue(a.getString(id), a.getString(id).contains(models))
        }
        for (id in listOf(R.string.voice_need_model, R.string.voice_need_xai_key, R.string.voice_unavailable)) {
            org.junit.Assert.assertTrue(a.getString(id), a.getString(id).contains(voice))
        }
    }

    /** A switch with no name of its own is read as just "switch, off"; each one is labelled by its row. */
    @Test fun settingsSwitchesAreNamed() = withChat { a, _ ->
        val unnamed = mutableListOf<String>()
        fun scan(root: View) {
            if (root is androidx.appcompat.widget.SwitchCompat && root.isShown) {
                // TalkBack names a switch from the view whose labelFor points at it.
                fun labelOf(v: View): String? = when {
                    v is android.widget.TextView && v.labelFor == root.id && v.text.isNotBlank() -> v.text.toString()
                    v is android.view.ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { labelOf(v.getChildAt(it)) }
                    else -> null
                }
                val name = root.contentDescription?.toString().orEmpty().ifBlank { root.text?.toString().orEmpty() }
                    .ifBlank { labelOf(root.parent as View).orEmpty() }
                if (name.isBlank()) unnamed += a.resources.getResourceEntryName(root.id)
            }
            if (root is android.view.ViewGroup) for (i in 0 until root.childCount) scan(root.getChildAt(i))
        }
        a.findViewById<View>(R.id.settingsButton).performClick(); idle()
        scan(a.supportFragmentManager.fragments.filterIsInstance<SettingsFragment>().first().requireView())
        for (row in listOf(R.id.settingsRowAppearance, R.id.settingsRowVoice, R.id.settingsRowHaptics,
                R.id.settingsRowModels, R.id.settingsRowAdvanced, R.id.settingsRowData)) {
            a.supportFragmentManager.fragments.filterIsInstance<SettingsFragment>().first()
                .requireView().findViewById<View>(row).performClick(); idle()
            val page = a.supportFragmentManager.fragments.filterIsInstance<SettingsDetailFragment>().last().requireView()
            // Photo's options only show with a photo picked; their switches still need names.
            page.findViewById<View>(R.id.backgroundPhotoOptions)?.visibility = View.VISIBLE
            idle()
            scan(page)
            a.supportFragmentManager.popBackStackImmediate(); idle()
        }
        for (make in listOf({ ToolsFragment() }, { InferenceParametersFragment() }, { AdvancedReasoningFragment() })) {
            val f = make()
            pushFragment(a, f)
            scan(f.requireView())
            a.supportFragmentManager.beginTransaction().remove(f).commitNow(); idle()
        }
        org.junit.Assert.assertEquals("switches with no spoken name", emptyList<String>(), unnamed)
    }

    /** At 1.3x text the four engine chips left "Engine" a letter wide; the label sits above them now. */
    @Test fun settingsVoiceLargeTextDark() {
        org.robolectric.RuntimeEnvironment.setFontScale(1.3f)
        try {
            withChat { a, _ ->
                openSettingsRow(a, R.id.settingsRowVoice)
                val label = a.findViewById<android.widget.TextView>(R.id.voiceEngineLabel)
                org.junit.Assert.assertEquals("Engine stays on one line", 1, label.lineCount)
                val chips = a.findViewById<View>(R.id.voiceEngineToggle)
                val card = chips.parent as View
                org.junit.Assert.assertTrue("chips fit inside the row", chips.right <= card.width - card.paddingEnd)
                snap(root(a), "settings_voice_large_text_dark")
            }
        } finally { org.robolectric.RuntimeEnvironment.setFontScale(1f) }
    }

    /** Labels under the Appearance tiles that end in "...": nothing there may be cut short. */
    private fun appearanceLabelsCut(a: MainActivity): List<String> {
        openSettingsRow(a, R.id.settingsRowAppearance); settle()
        val page = a.supportFragmentManager.fragments.filterIsInstance<SettingsDetailFragment>().last().requireView()
        val cut = mutableListOf<String>()
        fun scan(v: View) {
            if (v is android.widget.TextView && (v.id == R.id.choiceLabel || v.id == R.id.backgroundStyleLabel)) {
                val l = v.layout
                if (l != null && (0 until l.lineCount).any { l.getEllipsisCount(it) > 0 }) cut += v.text.toString()
            }
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) scan(v.getChildAt(i))
        }
        scan(page)
        return cut
    }

    /** At 1.3x text the last Chat text tile read "Extra lar..." and the Adaptive background "Adapt...". */
    @Test fun settingsAppearanceLargeTextDark() {
        org.robolectric.RuntimeEnvironment.setFontScale(1.3f)
        try {
            withChat { a, _ ->
                org.junit.Assert.assertEquals("tile labels cut short", emptyList<String>(), appearanceLabelsCut(a))
                a.findViewById<View>(R.id.backgroundStylePicker).let { it.requestRectangleOnScreen(android.graphics.Rect(0, 0, it.width, it.height), true) }; idle()
                snap(root(a), "settings_appearance_large_text_dark")
            }
        } finally { org.robolectric.RuntimeEnvironment.setFontScale(1f) }
    }

    /** A 360dp phone at the default text size leaves each of the five background labels about 56dp. */
    @Test @Config(qualifiers = "w360dp-h780dp-night-xxhdpi")
    fun settingsAppearanceNarrowDark() = withChat { a, _ ->
        org.junit.Assert.assertEquals("tile labels cut short", emptyList<String>(), appearanceLabelsCut(a))
        a.findViewById<View>(R.id.backgroundStylePicker).let { it.requestRectangleOnScreen(android.graphics.Rect(0, 0, it.width, it.height), true) }; idle()
                snap(root(a), "settings_appearance_narrow_dark")
    }

    /** Opening search swapped in AppCompat's gray back arrow, Material underline and thin clear glyph. */
    @Test fun settingsLibrarySearchDark() = withChat { a, _ ->
        SharedPreferencesHelper(a).saveCustomPrompts(listOf(Prompt("Standup", "Summarize yesterday.")))
        for ((name, make) in listOf<Pair<String, () -> androidx.fragment.app.Fragment>>(
            "settings_prompts_search_dark" to { PromptLibraryFragment() },
            "settings_system_messages_search_dark" to { SystemMessageLibraryFragment() },
        )) {
            val f = make()
            pushFragment(a, f)
            val bar = f.requireView().findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar)
            val item = bar.menu.findItem(R.id.action_search)
            item.expandActionView(); idle()
            val sv = item.actionView as androidx.appcompat.widget.SearchView
            sv.setQuery("s", false); idle()
            org.junit.Assert.assertNull("$name: no Material underline", sv.findViewById<View>(androidx.appcompat.R.id.search_plate).background)
            val clear = sv.findViewById<android.widget.ImageView>(androidx.appcompat.R.id.search_close_btn)
            assertSameGlyph("$name: the app's chevron collapses search", a,
                a.getDrawable(R.drawable.is_backarrow)!!, bar.collapseIcon!!)
            assertSameGlyph("$name: the app's clear glyph", a, a.getDrawable(R.drawable.ic_close_x)!!, clear.drawable)
            snap(root(a), name)
            item.collapseActionView(); idle()
            a.supportFragmentManager.beginTransaction().remove(f).commitNow(); idle()
        }
    }

    /** Dropdowns showed Material's filled triangle and the lists a down arrow; both are the line chevron now. */
    @Test fun settingsDisclosureChevronsDark() = withChat { a, _ ->
        val chevron = a.getDrawable(R.drawable.ic_expand_more)!!
        val prefs = SharedPreferencesHelper(a)
        prefs.saveCustomPrompts(listOf(Prompt("Standup", "Summarize yesterday.")))
        prefs.savePresets(listOf(Preset("p1", "Morning brief", "openai/gpt-5", SystemMessage("Default", ""),
            streaming = true, reasoning = false, conversationMode = false)))
        val editor = PresetEditFragment.newInstance(null)
        pushFragment(a, editor)
        for (id in listOf(R.id.autoCompleteModel, R.id.autoCompleteSystemMessage)) {
            var p = editor.requireView().findViewById<View>(id).parent
            while (p !is com.google.android.material.textfield.TextInputLayout) p = (p as View).parent
            assertSameGlyph("dropdown chevron", a, chevron, p.endIconDrawable!!)
        }
        snap(root(a), "settings_preset_editor_chevrons_dark")
        a.supportFragmentManager.beginTransaction().remove(editor).commitNow(); idle()
        for ((make, list, icon) in listOf(
            Triple<() -> androidx.fragment.app.Fragment, Int, Int>({ PromptLibraryFragment() }, R.id.prompt_recycler_view, R.id.expand_icon),
            Triple({ SystemMessageLibraryFragment() }, R.id.system_message_recycler_view, R.id.expand_icon),
            Triple({ PresetsListFragment() }, R.id.recyclerViewPresets, R.id.iconExpand),
        )) {
            val f = make()
            pushFragment(a, f)
            val row = f.requireView().findViewById<androidx.recyclerview.widget.RecyclerView>(list).getChildAt(0)
            assertSameGlyph("list expand chevron", a, chevron, row.findViewById<android.widget.ImageView>(icon).drawable)
            if (list == R.id.system_message_recycler_view) snap(root(a), "settings_list_chevrons_dark")
            a.supportFragmentManager.beginTransaction().remove(f).commitNow(); idle()
        }
    }

    /** Key fields showed Material's filled eye; the toggle uses the line eye, struck through once shown. */
    @Test fun settingsKeyFieldsUseTheLineEyeDark() = withChat { a, _ ->
        val eye = a.getDrawable(R.drawable.ic_eye)!!
        val eyeOff = a.getDrawable(R.drawable.ic_eye_off)!!
        for ((name, field, make) in listOf<Triple<String, Int, () -> androidx.fragment.app.DialogFragment>>(
            Triple("api", R.id.edit_text_lay) { SaveApiDialogFragment() },
            Triple("brave", R.id.edit_text_lay_brave_api) { SaveBraveApiDialogFragment() },
            Triple("lan", R.id.edit_text_lan_api_key_layout) { SaveLANDialogFragment() },
        )) {
            val f = make()
            f.show(a.supportFragmentManager, name); idle()
            val toggle = f.requireView().findViewById<View>(field)
                .findViewById<View>(com.google.android.material.R.id.text_input_end_icon) as android.widget.ImageView
            assertSameGlyph("$name: hidden key shows the eye", a, eye, toggle.drawable.current)
            toggle.performClick(); idle()
            assertSameGlyph("$name: shown key shows the struck eye", a, eyeOff, toggle.drawable.current)
            if (name == "api") snapDialogCentered(a, "settings_key_dialog_eye_dark")
            f.dismiss(); idle()
        }
    }

    /** In light, the field boxes on Inference and Advanced reasoning were #E0 on an #E1 page: invisible. */
    @Test @Config(qualifiers = LIGHT)
    fun settingsFieldsStandOutFromTheirPageLight() = withChat { a, _ ->
        for (make in listOf<() -> androidx.fragment.app.Fragment>({ InferenceParametersFragment() }, { AdvancedReasoningFragment() })) {
            val f = make()
            pushFragment(a, f)
            val page = (f.requireView().background as android.graphics.drawable.ColorDrawable).color
            val fields = mutableListOf<com.google.android.material.textfield.TextInputLayout>()
            fun scan(v: View) {
                if (v is com.google.android.material.textfield.TextInputLayout) fields += v
                if (v is android.view.ViewGroup) for (i in 0 until v.childCount) scan(v.getChildAt(i))
            }
            scan(f.requireView())
            org.junit.Assert.assertTrue(fields.isNotEmpty())
            for (field in fields) {
                val step = kotlin.math.abs((field.boxBackgroundColor and 0xFF) - (page and 0xFF))
                org.junit.Assert.assertTrue("${f.javaClass.simpleName}: box only $step gray steps off the page", step >= 6)
            }
            a.supportFragmentManager.beginTransaction().remove(f).commitNow(); idle()
        }
    }

    /** Library exports suggested bare prompts.json and system_messages.json; every export is gradation-*.json now. */
    @Test fun settingsLibraryExportsUseTheAppName() = withChat { a, _ ->
        val prefs = SharedPreferencesHelper(a)
        prefs.saveCustomPrompts(listOf(Prompt("Standup", "Summarize yesterday.")))
        prefs.saveCustomSystemMessages(prefs.getCustomSystemMessages() + SystemMessage("Terse", "Answer in one line."))
        for ((make, file) in listOf<Pair<() -> androidx.fragment.app.Fragment, String>>(
            { PromptLibraryFragment() } to "gradation-prompts.json",
            { SystemMessageLibraryFragment() } to "gradation-system-messages.json",
        )) {
            val f = make()
            pushFragment(a, f)
            f.requireView().findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar).menu
                .performIdentifierAction(R.id.action_export, 0); idle()
            val started = generateSequence { shadowOf(a).nextStartedActivityForResult?.intent }.toList()
            val save = started.firstOrNull { it.action == android.content.Intent.ACTION_CREATE_DOCUMENT }
            org.junit.Assert.assertEquals(file, save?.getStringExtra(android.content.Intent.EXTRA_TITLE))
            a.supportFragmentManager.beginTransaction().remove(f).commitNow(); idle()
        }
    }

    /** The Local network dialog asks for a "provider"; its error used to say "server type". */
    @Test fun settingsLanErrorMatchesItsHeader() = withChat { a, _ ->
        val f = SaveLANDialogFragment()
        f.show(a.supportFragmentManager, "lan"); idle()
        val v = f.requireView()
        v.findViewById<android.widget.RadioGroup>(R.id.lan_provider_group).clearCheck()
        v.findViewById<android.widget.EditText>(R.id.edit_text_lan_url).setText("http://10.0.0.23:11434")
        v.findViewById<View>(R.id.button_save_lan).performClick(); idle()
        val error = v.findViewById<android.widget.TextView>(R.id.lan_provider_error)
        org.junit.Assert.assertTrue(error.isShown)
        org.junit.Assert.assertTrue(error.text.toString(), error.text.contains("provider"))
        org.junit.Assert.assertTrue(a.getString(R.string.save_lan_select_provider).contains("provider"))
        snapDialogCentered(a, "settings_lan_pick_provider_dark")
        f.dismiss(); idle()
    }

    /** A field error drew Material's filled "!" and, on key fields, pushed the show/hide eye out. */
    @Test fun settingsFieldErrorsKeepTheirEndIconDark() = withChat { a, _ ->
        val t = TimeoutDialogFragment(); t.show(a.supportFragmentManager, "t"); idle()
        t.requireView().findViewById<android.widget.EditText>(R.id.edit_text_timeout).setText("99")
        t.requireView().findViewById<View>(R.id.button_save_timeout).performClick(); idle()
        val timeout = t.requireView().findViewById<com.google.android.material.textfield.TextInputLayout>(R.id.edit_text_layout_timeout)
        org.junit.Assert.assertNotNull("timeout error shows", timeout.error)
        org.junit.Assert.assertNull("no filled error glyph", timeout.errorIconDrawable)
        t.dismiss(); idle()
        val k = SaveApiDialogFragment(); k.show(a.supportFragmentManager, "k"); idle()
        k.requireView().findViewById<View>(R.id.button_saveapi).performClick(); idle()
        val key = k.requireView().findViewById<com.google.android.material.textfield.TextInputLayout>(R.id.edit_text_lay)
        org.junit.Assert.assertNotNull("key error shows", key.error)
        org.junit.Assert.assertNull("no filled error glyph", key.errorIconDrawable)
        org.junit.Assert.assertTrue("eye stays reachable", key.findViewById<View>(com.google.android.material.R.id.text_input_end_icon).isShown)
        snapDialogCentered(a, "settings_key_dialog_error_dark")
        k.dismiss(); idle()
        val editor = PresetEditFragment.newInstance(null)
        pushFragment(a, editor)
        editor.requireView().findViewById<View>(R.id.buttonSave).performClick(); idle()
        var p = editor.requireView().findViewById<View>(R.id.editPresetTitle).parent
        while (p !is com.google.android.material.textfield.TextInputLayout) p = (p as View).parent
        org.junit.Assert.assertNotNull("title error shows", p.error)
        org.junit.Assert.assertNull("no filled error glyph", p.errorIconDrawable)
    }

    /** Edit and delete refuse without Data & privacy > Destructive file tools; their rows say so now. */
    @Test fun settingsToolsNameTheDestructiveSwitchDark() = withChat { a, _ ->
        val prefs = SharedPreferencesHelper(a)
        val note = a.getString(R.string.tools_needs_destructive)
        fun warnings(): Map<String, String> {
            val f = ToolsFragment()
            pushFragment(a, f)
            val box = f.requireView().findViewById<android.view.ViewGroup>(R.id.tools_container)
            val out = (0 until box.childCount).map { box.getChildAt(it) }.associate { row ->
                row.findViewById<android.widget.TextView>(R.id.text_tool_title).text.toString() to
                    row.findViewById<android.widget.TextView>(R.id.text_permission_warning).let { if (it.isShown) it.text.toString() else "" }
            }
            a.supportFragmentManager.beginTransaction().remove(f).commitNow(); idle()
            return out
        }
        prefs.saveAllowDestructiveTools(false)
        val off = warnings()
        val edit = a.getString(R.string.tool_edit_file_name)
        val delete = a.getString(R.string.tool_delete_files_name)
        org.junit.Assert.assertTrue(off[edit].orEmpty().contains(note))
        org.junit.Assert.assertTrue("folder line kept", off[delete].orEmpty().contains(a.getString(R.string.tools_select_folder)))
        org.junit.Assert.assertTrue(off[delete].orEmpty().contains(note))
        org.junit.Assert.assertEquals("only the two destructive tools", 2, off.values.count { it.contains(note) })
        pushFragment(a, ToolsFragment())
        val box = a.findViewById<android.view.ViewGroup>(R.id.tools_container)
        box.getChildAt(1).let { it.requestRectangleOnScreen(android.graphics.Rect(0, 0, it.width, it.height), true) }; idle()
        snap(root(a), "settings_tools_destructive_note_dark")
        prefs.saveAllowDestructiveTools(true)
        org.junit.Assert.assertTrue("no note once it is on", warnings().values.none { it.contains(note) })
    }

    /** The Brave tools are left out without a key; the screen says they exist and where the key goes. */
    @Test fun settingsToolsMentionTheBraveToolsDark() = withChat { a, _ ->
        pushFragment(a, ToolsFragment())
        val note = a.findViewById<android.widget.TextView>(R.id.tools_brave_footnote)
        org.junit.Assert.assertEquals(View.VISIBLE, note.visibility)
        for (id in listOf(R.string.tool_brave_search_name, R.string.tool_brave_news_name, R.string.tool_find_nearby_places_name)) {
            org.junit.Assert.assertTrue(note.text.contains(a.getString(id)))
        }
        org.junit.Assert.assertTrue(note.text.contains("Settings > " + a.getString(R.string.settings_section_models)))
        note.requestRectangleOnScreen(android.graphics.Rect(0, 0, note.width, note.height), true); idle()
        snap(root(a), "settings_tools_brave_note_dark")
    }

    /** A value outside a parameter's range was dropped without a word while the field kept showing it. */
    @Test fun settingsInferenceSaysWhenAValueIsOutOfRangeDark() = withChat { a, _ ->
        val prefs = SharedPreferencesHelper(a)
        pushFragment(a, InferenceParametersFragment())
        fun field(edit: Int) = a.findViewById<android.widget.EditText>(edit)
        fun layout(id: Int) = a.findViewById<com.google.android.material.textfield.TextInputLayout>(id)
        a.findViewById<androidx.appcompat.widget.SwitchCompat>(R.id.tempSwitch).isChecked = true
        a.findViewById<androidx.appcompat.widget.SwitchCompat>(R.id.presPenaltySwitch).isChecked = true
        a.findViewById<androidx.appcompat.widget.SwitchCompat>(R.id.topKSwitch).isChecked = true
        val before = prefs.getInferenceTempValue()
        field(R.id.tempEdit).setText("7"); idle()
        org.junit.Assert.assertEquals("Enter a number from 0 to 5", layout(R.id.tempInputLayout).error?.toString())
        org.junit.Assert.assertEquals("not saved", before, prefs.getInferenceTempValue())
        field(R.id.presPenaltyEdit).setText("-3"); idle()
        org.junit.Assert.assertEquals("Enter a number from -2 to 2", layout(R.id.presPenaltyInputLayout).error?.toString())
        field(R.id.topKEdit).setText("0"); idle()
        org.junit.Assert.assertEquals("Enter a whole number from 1 to 100000", layout(R.id.topKInputLayout).error?.toString())
        org.junit.Assert.assertNull("no filled error glyph", layout(R.id.tempInputLayout).errorIconDrawable)
        snap(root(a), "settings_inference_out_of_range_dark")
        field(R.id.tempEdit).setText("1.5"); idle()
        org.junit.Assert.assertNull("a valid value clears it", layout(R.id.tempInputLayout).error)
        org.junit.Assert.assertEquals("1.5", prefs.getInferenceTempValue())
    }

    /** Data & privacy's bare "Import" and "Export" did not say they move your chats. */
    @Test fun settingsDataNamesWhatImportMoves() = withChat { a, _ ->
        openSettingsRow(a, R.id.settingsRowData)
        org.junit.Assert.assertEquals("Import chats", a.findViewById<android.widget.TextView>(R.id.importHistoryButton).text.toString())
        org.junit.Assert.assertEquals("Export chats", a.findViewById<android.widget.TextView>(R.id.exportHistoryButton).text.toString())
    }

    /** The Copy rows only change the answer-ready alert; they named nothing and stayed live with it off. */
    @Test fun settingsCopyRowsFollowNotificationsDark() = withChat { a, _ ->
        val prefs = SharedPreferencesHelper(a)
        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        prefs.saveNotiPreference(false)
        openSettingsRow(a, R.id.settingsRowData)
        val copies = listOf(R.id.copyOrdismissSwitch, R.id.copyOropenSwitch)
            .map { a.findViewById<androidx.appcompat.widget.SwitchCompat>(it) }
        for (sw in copies) {
            org.junit.Assert.assertFalse("rests while alerts are off", sw.isEnabled)
            org.junit.Assert.assertTrue((sw.parent as View).alpha < 1f)
        }
        snap(root(a), "settings_data_alerts_off_dark")
        a.findViewById<View>(R.id.notificationsSwitch).performClick(); idle()
        org.junit.Assert.assertTrue(prefs.getNotiPreference())
        for (sw in copies) {
            org.junit.Assert.assertTrue("live with alerts on", sw.isEnabled)
            org.junit.Assert.assertEquals(1f, (sw.parent as View).alpha)
        }
        val dismiss = a.getString(R.string.settings_copy_instead_dismiss)
        org.junit.Assert.assertTrue(dismiss.contains(a.getString(R.string.action_copy)) &&
            dismiss.contains(a.getString(R.string.notif_action_dismiss)))
        val open = a.getString(R.string.settings_copy_instead_open)
        org.junit.Assert.assertTrue(open.contains(a.getString(R.string.notif_action_open)))
    }

    /** The library row menu drew the Grok APK's filled pencil and bin beside the line icons. */
    @Test fun settingsLibraryRowMenuUsesLineGlyphsDark() = withChat { a, _ ->
        fun pixels(d: android.graphics.drawable.Drawable): IntArray {
            val c = d.constantState!!.newDrawable().mutate().apply { setTint(a.getColor(R.color.xai_ink)) }
            val bmp = android.graphics.Bitmap.createBitmap(48, 48, android.graphics.Bitmap.Config.ARGB_8888)
            c.setBounds(0, 0, 48, 48); c.draw(android.graphics.Canvas(bmp))
            return IntArray(48 * 48).also { bmp.getPixels(it, 0, 48, 0, 0, 48, 48) }
        }
        SharedPreferencesHelper(a).saveCustomPrompts(listOf(Prompt("Standup", "Summarize yesterday.")))
        val f = PromptLibraryFragment()
        pushFragment(a, f)
        f.requireView().findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.prompt_recycler_view)
            .getChildAt(0).findViewById<View>(R.id.menu_button).performClick(); idle()
        val menu = shadowOf(ApplicationProvider.getApplicationContext<Application>()).latestPopupWindow.contentView
        for ((row, glyph) in listOf(R.id.menu_edit to R.drawable.ic_msg_edit, R.id.menu_delete to R.drawable.ic_msg_delete)) {
            val start = menu.findViewById<android.widget.TextView>(row).compoundDrawablesRelative[0]!!
            org.junit.Assert.assertArrayEquals(pixels(a.getDrawable(glyph)!!), pixels(start))
        }
        snap(menu, "settings_library_row_menu_dark")
    }

    /** The library rows opened their Edit / Delete menu from an "Edit" note glyph; every other row uses the overflow. */
    @Test fun settingsLibraryRowsUseTheOverflowDark() = withChat { a, _ ->
        fun pixels(d: android.graphics.drawable.Drawable): IntArray {
            val c = d.constantState!!.newDrawable().mutate().apply { setTint(a.getColor(R.color.xai_ink)) }
            val bmp = android.graphics.Bitmap.createBitmap(48, 48, android.graphics.Bitmap.Config.ARGB_8888)
            c.setBounds(0, 0, 48, 48); c.draw(android.graphics.Canvas(bmp))
            return IntArray(48 * 48).also { bmp.getPixels(it, 0, 48, 0, 0, 48, 48) }
        }
        val more = pixels(a.getDrawable(R.drawable.ic_more_vert)!!)
        val prefs = SharedPreferencesHelper(a)
        prefs.saveCustomPrompts(listOf(Prompt("Standup", "Summarize yesterday.")))
        prefs.savePresets(listOf(Preset("p1", "Morning brief", "openai/gpt-5", SystemMessage("Default", ""),
            streaming = true, reasoning = false, conversationMode = false)))
        for ((make, list, button) in listOf(
            Triple<() -> androidx.fragment.app.Fragment, Int, Int>({ PromptLibraryFragment() }, R.id.prompt_recycler_view, R.id.menu_button),
            Triple({ SystemMessageLibraryFragment() }, R.id.system_message_recycler_view, R.id.menu_button),
            Triple({ PresetsListFragment() }, R.id.recyclerViewPresets, R.id.iconEditPreset),
        )) {
            val f = make()
            pushFragment(a, f)
            val trigger = f.requireView().findViewById<androidx.recyclerview.widget.RecyclerView>(list)
                .getChildAt(0).findViewById<android.widget.ImageView>(button)
            org.junit.Assert.assertArrayEquals(more, pixels(trigger.drawable))
            org.junit.Assert.assertEquals(a.getString(R.string.grok_history_more), trigger.contentDescription)
            if (list == R.id.system_message_recycler_view) snap(root(a), "settings_library_rows_overflow_dark")
            a.supportFragmentManager.beginTransaction().remove(f).commitNow(); idle()
        }
    }

    /** The glyph checks forgive a few edge pixels; they must still tell the nearest pairs apart. */
    @Test fun glyphComparisonTellsNearGlyphsApart() = withChat { a, _ ->
        for ((x, y) in listOf(R.drawable.ic_eye to R.drawable.ic_eye_off, R.drawable.is_backarrow to R.drawable.ic_expand_more,
                R.drawable.ic_close_x to R.drawable.ic_check)) {
            org.junit.Assert.assertThrows(AssertionError::class.java) {
                assertSameGlyph("pair", a, a.getDrawable(x)!!, a.getDrawable(y)!!)
            }
        }
        assertSameGlyph("itself", a, a.getDrawable(R.drawable.ic_eye)!!, a.getDrawable(R.drawable.ic_eye)!!)
    }

    /** A search with no match showed "No prompts yet. Tap Add..." while the library was full. */
    @Test fun settingsPromptSearchSaysNoMatchDark() = withChat { a, _ ->
        SharedPreferencesHelper(a).saveCustomPrompts(listOf(Prompt("Standup", "Summarize yesterday.")))
        val f = PromptLibraryFragment()
        pushFragment(a, f)
        val bar = f.requireView().findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar)
        val item = bar.menu.findItem(R.id.action_search)
        item.expandActionView(); idle()
        val sv = item.actionView as androidx.appcompat.widget.SearchView
        val empty = f.requireView().findViewById<android.widget.TextView>(R.id.promptsEmptyView)
        sv.setQuery("zzz", false); idle()
        org.junit.Assert.assertTrue(empty.isShown)
        org.junit.Assert.assertEquals(a.getString(R.string.prompts_no_match), empty.text.toString())
        snap(root(a), "settings_prompts_no_match_dark")
        sv.setQuery("", false); idle()
        org.junit.Assert.assertFalse("the prompt is back", empty.isShown)
        item.collapseActionView(); idle()
        a.supportFragmentManager.beginTransaction().remove(f).commitNow(); idle()
        SharedPreferencesHelper(a).saveCustomPrompts(emptyList())
        val g = PromptLibraryFragment()
        pushFragment(a, g)
        org.junit.Assert.assertEquals(a.getString(R.string.prompts_empty),
            g.requireView().findViewById<android.widget.TextView>(R.id.promptsEmptyView).text.toString())
        a.supportFragmentManager.beginTransaction().remove(g).commitNow(); idle()
        // System messages always lists Default, so it had no empty view: a miss was a blank page.
        val m = SystemMessageLibraryFragment()
        pushFragment(a, m)
        val mBar = m.requireView().findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar)
        val mItem = mBar.menu.findItem(R.id.action_search)
        mItem.expandActionView(); idle()
        val mSv = mItem.actionView as androidx.appcompat.widget.SearchView
        val mEmpty = m.requireView().findViewById<android.widget.TextView>(R.id.systemMessagesEmptyView)
        org.junit.Assert.assertFalse(mEmpty.isShown)
        mSv.setQuery("zzz", false); idle()
        org.junit.Assert.assertTrue(mEmpty.isShown)
        org.junit.Assert.assertEquals(a.getString(R.string.system_messages_no_match), mEmpty.text.toString())
        snap(root(a), "settings_system_messages_no_match_dark")
        mSv.setQuery("", false); idle()
        org.junit.Assert.assertFalse(mEmpty.isShown)
    }

    @Test fun settingsSectionsDark() = withChat { a, _ ->
        for ((row, name) in listOf(
            R.id.settingsRowModels to "settings_models_dark",
            R.id.settingsRowAdvanced to "settings_advanced_dark",
            R.id.settingsRowData to "settings_data_dark",
        )) {
            openSettingsRow(a, row)
            snap(root(a), name)
            a.supportFragmentManager.popBackStackImmediate(); a.supportFragmentManager.popBackStackImmediate(); idle()
        }
    }

    @Test fun chatDictatingDark() = withVoice { a, chat ->
        dictateInto(a, chat)
        snap(root(a), "chat_dictating_dark")
    }

    @Test fun chatTranscribingDark() = withVoice { a, chat ->
        val d = dictationOf(chat)
        d.onStateChanged(VoiceInput.State.LISTENING)
        d.onStateChanged(VoiceInput.State.TRANSCRIBING)
        idle()
        snap(root(a), "chat_transcribing_dark")
    }

    @Test fun dictationPastesAndNeverSends() = withVoice { a, chat ->
        val d = dictateInto(a, chat)
        d.onStateChanged(VoiceInput.State.IDLE)
        idle()
        val field = a.findViewById<android.widget.EditText>(R.id.chatEditText)
        org.junit.Assert.assertEquals("Quick question. How do I center a div in flexbox without", field.text.toString())
        org.junit.Assert.assertTrue(
            field.text.getSpans(0, field.length(), android.text.style.ForegroundColorSpan::class.java).isEmpty()
        )
        org.junit.Assert.assertTrue(ViewModelProvider(a)[ChatViewModel::class.java].chatMessages.value.isNullOrEmpty())
        org.junit.Assert.assertEquals(View.VISIBLE, a.findViewById<View>(R.id.modelNameTextView).visibility)
        org.junit.Assert.assertEquals(View.GONE, a.findViewById<View>(R.id.voiceWave).visibility)
    }

    @Test fun cloudResultPastesAtCaret() = withVoice { a, chat ->
        val d = dictationOf(chat)
        val field = a.findViewById<android.widget.EditText>(R.id.chatEditText)
        field.setText("Summarize: ")
        d.onStateChanged(VoiceInput.State.LISTENING)
        d.onStateChanged(VoiceInput.State.TRANSCRIBING)
        d.onStateChanged(VoiceInput.State.IDLE)
        d.onCommit("the meeting notes")
        org.junit.Assert.assertEquals("Summarize: the meeting notes", field.text.toString())
    }

    @Test fun sendWithoutKeySaysWhy() = withChat { a, _ ->
        a.findViewById<android.widget.EditText>(R.id.chatEditText).setText("Hello?")
        a.findViewById<View>(R.id.sendChatButton).performClick()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400))
        val notice = a.findViewById<android.view.ViewGroup>(android.R.id.content).findViewWithTag<android.widget.TextView>("glass_notice")
        org.junit.Assert.assertNotNull("no notice shown", notice)
        org.junit.Assert.assertEquals(a.getString(R.string.notice_need_key), notice.text.toString())
        snap(root(a), "notice_need_key_dark")
    }

    @Test fun backdropRunsUnderStatusBar() = withChat { a, _ ->
        // Pretend a phone: 40dp status bar, 24dp gesture bar.
        val d = a.resources.displayMetrics.density
        val insets = androidx.core.view.WindowInsetsCompat.Builder()
            .setInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars(), androidx.core.graphics.Insets.of(0, (40 * d).toInt(), 0, 0))
            .setInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars(), androidx.core.graphics.Insets.of(0, 0, 0, (24 * d).toInt()))
            .build()
        val content = a.findViewById<View>(R.id.rootLayout)
        androidx.core.view.ViewCompat.dispatchApplyWindowInsets(content, insets)
        idle()
        val backdrop = a.findViewById<View>(R.id.chatBackdrop)
        val loc = IntArray(2); backdrop.getLocationInWindow(loc)
        val rootLoc = IntArray(2); content.getLocationInWindow(rootLoc)
        org.junit.Assert.assertEquals("backdrop starts at the very top", rootLoc[1], loc[1])
        org.junit.Assert.assertEquals(content.height, backdrop.height)
        val bar = a.findViewById<View>(R.id.topBarGlass)
        org.junit.Assert.assertTrue("bar content clears the status bar", bar.paddingTop >= (40 * d).toInt())
        snap(root(a), "chat_insets_dark")
    }

    @Test fun chatTextSizeFromAppearance() = withChat { a, _ ->
        openSettingsRow(a, R.id.settingsRowAppearance)
        a.findViewById<View>(R.id.chatTextXL).performClick(); idle()
        org.junit.Assert.assertEquals(130, SharedPreferencesHelper(a).getFontSizeCh())
        a.supportFragmentManager.popBackStackImmediate(); a.supportFragmentManager.popBackStackImmediate(); idle()
        seedConversation(a); idle()
        snap(root(a), "chat_text_xl_dark")
    }

    @Test fun demoModelStreamsWithoutKey() = withChat { a, _ ->
        val vm = ViewModelProvider(a)[ChatViewModel::class.java]
        org.junit.Assert.assertTrue("demo is in the model list",
            SharedPreferencesHelper(a).getCustomModels().any { DemoModel.isDemo(it.apiIdentifier) })
        vm.setModel(DemoModel.ID); idle()
        a.findViewById<android.widget.EditText>(R.id.chatEditText).setText("Hi! What can you do?")
        a.findViewById<View>(R.id.sendChatButton).performClick()
        waitFor(30_000) { vm.isAwaitingResponse.value == false && (vm.chatMessages.value?.size ?: 0) >= 2 }
        idle()
        val reply = vm.chatMessages.value.orEmpty().last()
        org.junit.Assert.assertEquals("assistant", reply.role)
        // The demo rotates its two ask scripts between turns (see DemoModel.reply), so
        // either script's opening proves a real demo reply arrived.
        val replyText = vm.getMessageText(reply.content)
        org.junit.Assert.assertTrue(replyText.contains("demo model") || replyText.contains("Good question."))
        org.junit.Assert.assertFalse("thinking came through", reply.reasoning.isNullOrBlank())
        snap(root(a), "chat_demo_reply_dark")
    }

    /** Main Chat Continue adds its own bubble, one-message Delete keeps the rest, and
     *  hand-editing the newest reply parks the old wording as a branch. */
    @Test fun mainChatContinueDeleteAndEditBranch() = withChat { a, _ ->
        val vm = ViewModelProvider(a)[ChatViewModel::class.java]
        vm.setModel(DemoModel.ID); idle()
        a.findViewById<android.widget.EditText>(R.id.chatEditText).setText("Hi! What can you do?")
        a.findViewById<View>(R.id.sendChatButton).performClick()
        waitFor(30_000) { vm.isAwaitingResponse.value == false && (vm.chatMessages.value?.size ?: 0) >= 2 }
        idle()
        org.junit.Assert.assertTrue("empty composer ends on a reply: Continue", vm.canContinueChat())
        val beforeContinue = vm.chatMessages.value.orEmpty().size
        // Through the button, not the ViewModel: this is the wiring a tap actually takes.
        a.findViewById<View>(R.id.sendChatButton).performClick()
        waitFor(30_000) { vm.isAwaitingResponse.value == false && vm.chatMessages.value.orEmpty().size == beforeContinue + 1 }
        idle()
        val afterContinue = vm.chatMessages.value.orEmpty()
        org.junit.Assert.assertEquals("assistant", afterContinue.last().role)
        org.junit.Assert.assertTrue(
            "the hidden continue prompt never shows",
            afterContinue.none { vm.getMessageText(it.content) == RpPromptEngine.CONTINUE_USER_TURN },
        )
        val continuationText = vm.getMessageText(afterContinue.last().content)
        // Delete one message: the first reply goes, the continuation after it stays.
        vm.deleteMessageOnly(1); idle()
        val afterDelete = vm.chatMessages.value.orEmpty()
        org.junit.Assert.assertEquals(beforeContinue, afterDelete.size)
        org.junit.Assert.assertEquals(continuationText, vm.getMessageText(afterDelete.last().content))
        // Hand-edit the newest reply: the old wording becomes a branch you can flip back to.
        val lastIndex = afterDelete.lastIndex
        vm.updateMessageAt(lastIndex, "Edited continuation."); idle()
        org.junit.Assert.assertEquals("Edited continuation.", vm.getMessageText(vm.chatMessages.value.orEmpty().last().content))
        org.junit.Assert.assertEquals(2, vm.getForkNavForMessage(lastIndex)?.totalVariants)
        vm.navigateFork(-1); idle()
        org.junit.Assert.assertEquals(
            "flipping back shows the pre-edit wording, nothing merged in",
            continuationText, vm.getMessageText(vm.chatMessages.value.orEmpty().last().content),
        )
        vm.navigateFork(1); idle()
        org.junit.Assert.assertEquals("Edited continuation.", vm.getMessageText(vm.chatMessages.value.orEmpty().last().content))
    }

    /** Leaving a chat mid-stream lets the turn finish and save instead of cancelling it. */
    @Test fun leavingMidStreamFinishesAndSavesTheReply() = withChat { a, _ ->
        val vm = ViewModelProvider(a)[ChatViewModel::class.java]
        vm.setModel(DemoModel.ID); idle()
        DemoModel.pace = 1f
        var atLeave = ""
        try {
            a.findViewById<android.widget.EditText>(R.id.chatEditText).setText("Tell me about the demo model please.")
            a.findViewById<View>(R.id.sendChatButton).performClick()
            // Awaiting flips synchronously, before first token. Wait until real reply text
            // is actually streaming, so this leaves mid-reply, not mid-thinking.
            waitFor(15_000) {
                val last = vm.chatMessages.value.orEmpty().lastOrNull()
                last != null && last.role == "assistant" &&
                    vm.getMessageText(last.content).length > 100
            }
            atLeave = vm.chatMessages.value.orEmpty().lastOrNull()
                ?.let { vm.getMessageText(it.content) }.orEmpty()
            vm.startNewChat()
            waitFor(30_000) {
                vm.isAwaitingResponse.value != true && vm.chatMessages.value.orEmpty().isEmpty()
            }
        } finally {
            DemoModel.pace = 0.02f
        }
        settle()
        val saved = kotlinx.coroutines.runBlocking { db.chatDao().getAllSessionsOnce() }
            .firstOrNull { it.chatMode() == ChatMode.ASK }
        org.junit.Assert.assertNotNull("the finished reply was saved", saved)
        vm.loadChat(saved!!.id); settle()
        val reopened = vm.chatMessages.value.orEmpty()
        org.junit.Assert.assertEquals("assistant", reopened.last().role)
        val finalText = vm.getMessageText(reopened.last().content)
        // The demo rotates scripts between tests, so compare lengths, not wording: the
        // saved reply ran well past where it was when the chat was left.
        org.junit.Assert.assertTrue(
            "saved reply is the finished one (at leave: ${atLeave.length} chars, saved: ${finalText.length})",
            finalText.length > atLeave.length + 50,
        )
    }

    /** A clear-chat autosend handoff sent right after New Chat waits for the switch to
     *  land, then sends into the fresh chat instead of being refused as "still opening". */
    @Test fun clearChatAutosendLandsInTheFreshChat() = withChat { a, _ ->
        val vm = ViewModelProvider(a)[ChatViewModel::class.java]
        seedConversation(a); idle()
        vm.setModel(DemoModel.ID); idle()
        vm.startNewChat()
        vm.consumeSharedTextautosend("hello from share")
        waitFor(30_000) {
            vm.chatMessages.value.orEmpty().any {
                vm.getMessageText(it.content) == "hello from share"
            }
        }
        waitFor(30_000) {
            vm.isAwaitingResponse.value == false &&
                vm.chatMessages.value.orEmpty().lastOrNull()?.role == "assistant"
        }
        val messages = vm.chatMessages.value.orEmpty()
        org.junit.Assert.assertEquals(2, messages.size)
        org.junit.Assert.assertEquals("user", messages.first().role)
    }

    @Test fun micHiddenWithoutAnyEngine() {
        // No recognizer and no voice model: nothing to dictate with.
        VoiceInput.deviceAvailableOverride = false
        try {
            withChat { a, _ -> org.junit.Assert.assertEquals(View.GONE, a.findViewById<View>(R.id.speechButton).visibility) }
        } finally { VoiceInput.deviceAvailableOverride = null }
    }

    @Test fun settingsVoiceCloudDark() = withVoice { a, _ ->
        SharedPreferencesHelper(a).setVoiceInputProvider(VoiceEngine.CLOUD.key)
        SharedPreferencesHelper(a).setVoiceInputModel("openai/whisper-1")
        openSettingsRow(a, R.id.settingsRowVoice)
        snap(root(a), "settings_voice_cloud_dark")
    }

    // ---- Grok-form chrome: mode tabs, anchored popover, pull-to-dismiss ----

    @Test fun chatRoleplayTabDark() = withChat { a, _ ->
        a.findViewById<View>(R.id.tabRoleplay).performClick(); settle()
        org.junit.Assert.assertTrue(a.findViewById<View>(R.id.tabRoleplay).isSelected)
        org.junit.Assert.assertEquals(View.GONE, a.findViewById<View>(R.id.emptyAction).visibility)
        snap(root(a), "chat_rp_empty_dark")
        // Mode persists across tests; leave the app in Chat.
        a.findViewById<View>(R.id.tabChat).performClick(); settle()
    }

    @Test fun manageModelsFromPopoverDark() = withChat { a, _ ->
        a.findViewById<View>(R.id.modelNameTextView).performClick(); idle()
        val footer = a.findViewById<android.view.ViewGroup>(R.id.popoverFooter)
        footer.getChildAt(0).performClick(); idle()
        snap(root(a), "manage_models_dark")
        // Long-press a row: the options sheet names the model, then Edit / Open page / Remove.
        val list = a.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.recyclerViewModels)
        val row = (0 until list.childCount).map { list.getChildAt(it) }.first {
            it.findViewById<android.widget.TextView>(R.id.textModelName).text != "Free"
        }
        row.performLongClick(); idle()
        snapDialog(a, "model_options_dark")
        org.robolectric.shadows.ShadowDialog.getLatestDialog()?.dismiss(); idle()
        // The add button's menu: catalog, local network, or by id.
        a.findViewById<View>(R.id.modelPickerAdd).performClick(); idle()
        snap(root(a), "models_add_menu_dark")
    }

    @Test fun openRouterCatalogDark() = withChat { a, _ ->
        SharedPreferencesHelper(a).saveOpenRouterModels(listOf(
            LlmModel("Anthropic: Claude Opus 4.1", "anthropic/claude-opus-4.1", isVisionCapable = true, isReasoningCapable = true, created = 5),
            LlmModel("OpenAI: GPT-5", "openai/gpt-5", isVisionCapable = true, isReasoningCapable = true, created = 6),
            LlmModel("Google: Gemini 2.5 Flash Image", "google/gemini-2.5-flash-image", isVisionCapable = true, isImageGenerationCapable = true, created = 4),
            LlmModel("DeepSeek: V3.1 (free)", "deepseek/deepseek-chat-v3.1:free", isVisionCapable = false, created = 3),
            LlmModel("Mistral: Magistral Medium", "mistralai/magistral-medium-2506", isVisionCapable = false, created = 2),
            LlmModel("Qwen: Qwen3 Coder", "qwen/qwen3-coder", isVisionCapable = false, created = 1),
            LlmModel("Sao10K: Euryale 70B", "sao10k/l3-euryale-70b", isVisionCapable = false, created = 0),
        ))
        pushFragment(a, OpenRouterModelsFragment())
        snap(root(a), "openrouter_models_dark")
    }

    /** Regression: the grabber panel must follow a downward drag and dismiss on release. */
    @Test fun controlsPanelPullDownDismissesDark() = withChat { a, _ ->
        a.findViewById<View>(R.id.controlsButton).performClick(); idle()
        val panel = a.findViewById<View>(R.id.headerContainer)
        org.junit.Assert.assertEquals(View.VISIBLE, panel.visibility)
        val loc = IntArray(2).also { panel.getLocationOnScreen(it) }
        val x = loc[0] + panel.width / 2f
        val y = loc[1] + 12f
        val t0 = android.os.SystemClock.uptimeMillis()
        fun ev(action: Int, dy: Float, dt: Long) =
            android.view.MotionEvent.obtain(t0, t0 + dt, action, x, y + dy, 0).also { it.setLocation(x - loc[0], y + dy - loc[1]) }
        panel.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_DOWN, 0f, 0))
        panel.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_MOVE, 40f, 30))
        panel.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_MOVE, panel.height * 0.45f, 80))
        org.junit.Assert.assertTrue("panel should follow the finger", panel.translationY > panel.height * 0.3f)
        snap(root(a), "controls_panel_pull_dark")
        panel.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_UP, panel.height * 0.45f, 400))
        idle()
        org.junit.Assert.assertEquals(View.GONE, panel.visibility)
    }

    /** Regression: wide swipes page History | Chat | Roleplay, and swipe the history closed. */
    @Test fun wideSwipesNavigateDark() = withChat { a, _ ->
        val root = a.findViewById<View>(R.id.fragment_container).let { it as? SwipeNavLayout ?: (it.parent as View) }
        val w = root.width.toFloat()
        val y = root.height * 0.45f
        // Mode persists across tests; start from Chat.
        a.findViewById<View>(R.id.tabChat).performClick(); settle()
        swipe(root, w * 0.85f, w * 0.15f, y)
        org.junit.Assert.assertTrue("left swipe → Roleplay", a.findViewById<View>(R.id.tabRoleplay).isSelected)
        swipe(root, w * 0.15f, w * 0.85f, y)
        org.junit.Assert.assertTrue("right swipe → Chat", a.findViewById<View>(R.id.tabChat).isSelected)
        // A short nudge must not navigate (a sixth of the width commits; this is well under).
        swipe(root, w * 0.5f, w * 0.56f, y)
        org.junit.Assert.assertEquals(View.GONE, a.findViewById<View>(R.id.historyDrawerContainer).visibility)
        swipe(root, w * 0.15f, w * 0.85f, y)
        val drawer = a.findViewById<View>(R.id.historyDrawerContainer)
        org.junit.Assert.assertEquals("right swipe in Chat → history", View.VISIBLE, drawer.visibility)
        swipe(drawer, w * 0.85f, w * 0.15f, y)
        org.junit.Assert.assertEquals("left swipe closes history", View.GONE, drawer.visibility)
    }

    /** Regression: the tab underline sits centred under the active word. */
    @Test fun modeTabUnderlineCentredDark() = withChat { a, _ ->
        for (id in listOf(R.id.tabRoleplay, R.id.tabChat)) {
            a.findViewById<View>(id).performClick(); idle()
            val tab = a.findViewById<android.widget.TextView>(id)
            val ind = a.findViewById<View>(R.id.modeTabIndicator)
            val tl = IntArray(2).also { tab.getLocationInWindow(it) }
            val il = IntArray(2).also { ind.getLocationInWindow(it) }
            val textCenter = tl[0] + tab.width / 2f
            val indCenter = il[0] + ind.width / 2f
            org.junit.Assert.assertEquals(textCenter, indCenter, 2f)
        }
    }

    // ---- Theme UI: glass toggles, ambient backgrounds ----

    @Test fun settingsAppearanceDark() = withChat { a, _ ->
        SharedPreferencesHelper(a).saveBackgroundStyle(AmbientBackgroundView.Style.DRIFT.key)
        openSettingsRow(a, R.id.settingsRowAppearance); settle(); snap(root(a), "settings_appearance_dark")
        // Only the open section is inflated; the others are never built.
        org.junit.Assert.assertNotNull(a.findViewById<View>(R.id.appearanceSection))
        for (id in listOf(R.id.voiceSection, R.id.hapticsSection, R.id.modelsSection, R.id.advancedSection, R.id.dataSection))
            org.junit.Assert.assertNull(a.findViewById<View>(id))
        SharedPreferencesHelper(a).saveBackgroundStyle(AmbientBackgroundView.Style.OFF.key)
    }

    @Test fun settingsTogglesDark() = withChat { a, _ -> toggles(a, "settings_toggles_dark") }

    @Test fun chatWithBackgroundDark() = withChat { a, _ ->
        SharedPreferencesHelper(a).saveBackgroundStyle(AmbientBackgroundView.Style.DRIFT.key)
        idle()
        val ambient = a.findViewById<AmbientBackgroundView>(R.id.ambientBackground)
        org.junit.Assert.assertEquals(AmbientBackgroundView.Style.DRIFT, ambient.resolvedStyle)
        snap(root(a), "chat_background_drift_dark")
        SharedPreferencesHelper(a).saveBackgroundStyle(AmbientBackgroundView.Style.OFF.key)
    }

    @Test fun chatWithPhotoBackgroundDark() = withChat { a, _ ->
        seedBackgroundPhoto(a)
        SharedPreferencesHelper(a).saveBackgroundStyle(AmbientBackgroundView.Style.PHOTO.key)
        idle(); awaitPhoto(); idle()
        snap(root(a), "chat_background_photo_dark")
        SharedPreferencesHelper(a).saveBackgroundStyle(AmbientBackgroundView.Style.OFF.key)
    }

    @Test fun settingsAppearancePhotoDark() = withChat { a, _ ->
        seedBackgroundPhoto(a)
        SharedPreferencesHelper(a).saveBackgroundStyle(AmbientBackgroundView.Style.PHOTO.key)
        openSettingsRow(a, R.id.settingsRowAppearance); settle(); awaitPhoto(); settle()
        org.junit.Assert.assertTrue(a.findViewById<View>(R.id.backgroundPhotoOptions).isShown)
        snap(root(a), "settings_appearance_photo_dark")
        val choose = a.findViewById<View>(R.id.backgroundPhotoChoose)
        choose.requestRectangleOnScreen(android.graphics.Rect(0, 0, choose.width, choose.height), true); idle()
        snap(root(a), "settings_appearance_photo_options_dark")
        SharedPreferencesHelper(a).saveBackgroundStyle(AmbientBackgroundView.Style.OFF.key)
    }

    @Test fun swipeMidDragDark() = withChat { a, chat ->
        val root = chat.requireView()
        drag(root, -root.width * 0.3f, release = false, stepMs = 40L)
        // Side by side: the old page (a snapshot) under the finger, the next page right beside it.
        val shot = pagerShots(a).single()
        org.junit.Assert.assertEquals(-root.width * 0.3f, shot.translationX, root.width * 0.05f)
        val page = a.findViewById<View>(R.id.chatFrameView)
        org.junit.Assert.assertEquals(root.width * 0.7f, page.translationX, root.width * 0.05f)
        org.junit.Assert.assertTrue("next mode is already behind the snapshot", a.findViewById<View>(R.id.tabRoleplay).isSelected)
        snap(root(a), "swipe_mid_dark")
    }

    /** Drift (and any live ambient) used to break the pager snapshot, so swipes did nothing. */
    @Test fun swipeMidDragWithDriftBackground() = withChat { a, chat ->
        SharedPreferencesHelper(a).saveBackgroundStyle(AmbientBackgroundView.Style.DRIFT.key)
        idle()
        val ambient = a.findViewById<AmbientBackgroundView>(R.id.ambientBackground)
        // Simulate a live AGSL frame that left RuntimeShader on the shared paint, then a
        // software pager snapshot (drawToBitmap). That used to throw and cancel the swipe.
        val paint = AmbientBackgroundView::class.java.getDeclaredField("fieldPaint").apply {
            isAccessible = true
        }.get(ambient) as android.graphics.Paint
        paint.shader = android.graphics.RuntimeShader(
            "uniform float2 res; half4 main(float2 p) { return half4(0.5, 0.5, 0.5, 0.1); }"
        )
        val soft = android.graphics.Bitmap.createBitmap(
            ambient.width.coerceAtLeast(1), ambient.height.coerceAtLeast(1),
            android.graphics.Bitmap.Config.ARGB_8888
        )
        ambient.draw(android.graphics.Canvas(soft))
        soft.recycle()
        org.junit.Assert.assertNull("AGSL must not stay on the paint after a software draw", paint.shader)

        val root = chat.requireView()
        drag(root, -root.width * 0.3f, release = false, stepMs = 40L)
        org.junit.Assert.assertTrue(
            "pager snapshot must succeed with a live ambient background",
            pagerShots(a).isNotEmpty()
        )
        org.junit.Assert.assertTrue(a.findViewById<View>(R.id.tabRoleplay).isSelected)
        SharedPreferencesHelper(a).saveBackgroundStyle(AmbientBackgroundView.Style.OFF.key)
    }

    @Test fun swipeCancelComesBack() = withChat { a, chat ->
        val root = chat.requireView()
        drag(root, -root.width * 0.08f, release = true, stepMs = 120L)
        idle()
        org.junit.Assert.assertTrue(a.findViewById<View>(R.id.tabChat).isSelected)
        org.junit.Assert.assertTrue(pagerShots(a).isEmpty())
        org.junit.Assert.assertEquals(0f, a.findViewById<View>(R.id.chatFrameView).translationX, 0.5f)
    }

    @Test fun tabTapSlidesWithoutGap() = withChat { a, _ ->
        Settings.Global.putFloat(a.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        a.findViewById<View>(R.id.tabRoleplay).performClick()
        // First frame: the old page (snapshot) in place, the new one exactly a page to its right.
        val shot = pagerShots(a).single()
        val page = a.findViewById<View>(R.id.chatFrameView)
        org.junit.Assert.assertEquals(0f, shot.translationX, 0.5f)
        org.junit.Assert.assertEquals(page.width.toFloat(), page.translationX - shot.translationX, 2f)
        idle()
        org.junit.Assert.assertTrue(a.findViewById<View>(R.id.tabRoleplay).isSelected)
        org.junit.Assert.assertTrue(pagerShots(a).isEmpty())
        org.junit.Assert.assertEquals(0f, page.translationX, 0.5f)
    }

    @Test fun swipeCommitsToNextTab() = withChat { a, chat ->
        val root = chat.requireView()
        drag(root, -root.width * 0.3f, release = true, stepMs = 40L)
        idle()
        org.junit.Assert.assertTrue(a.findViewById<View>(R.id.tabRoleplay).isSelected)
        org.junit.Assert.assertEquals(0f, a.findViewById<View>(R.id.chatFrameView).translationX, 0.5f)
        a.findViewById<View>(R.id.tabChat).performClick(); settle()
    }

    @Test fun swipeRightFromChatPullsHistory() = withChat { a, chat ->
        val root = chat.requireView()
        drag(root, root.width * 0.3f, release = false, stepMs = 40L)
        val panel = a.findViewById<View>(R.id.historyDrawerContainer)
        org.junit.Assert.assertTrue(panel.isShown)
        org.junit.Assert.assertTrue("drawer tracks the finger", panel.translationX > -root.width * 0.8f && panel.translationX < 0f)
        snap(root(a), "swipe_history_mid_dark")
    }

    /** Closing history: the chat rides the panel's edge like the next page, never underneath it. */
    @Test fun historyCloseMidDragDark() = withChat { a, _ ->
        seedHistory()
        a.findViewById<View>(R.id.openSavedChatsButton).performClick(); idle()
        val panel = a.findViewById<View>(R.id.historyDrawerContainer)
        // Through the window like a real finger: the panel moves under it, so its own
        // coordinates shift with every step (it used to flip between two positions).
        drag(root(a), -panel.width * 0.4f, release = false, stepMs = 40L)
        val chat = a.findViewById<View>(R.id.rootLayout)
        org.junit.Assert.assertEquals("panel follows the finger", -panel.width * 0.4f, panel.translationX, panel.width * 0.06f)
        org.junit.Assert.assertEquals(panel.translationX + panel.width, chat.translationX, 2f)
        snap(root(a), "history_close_mid_dark")
    }

    /** Mid-swipe the tab highlight is part way: neither tab is fully lit, neither fully dim. */
    @Test fun tabHighlightFollowsTheSwipe() = withChat { a, chat ->
        a.findViewById<View>(R.id.tabChat).performClick(); settle()
        val root = chat.requireView()
        drag(root, -root.width * 0.5f, release = false, stepMs = 40L)
        val ink = androidx.core.content.ContextCompat.getColor(a, R.color.xai_ink)
        val mute = androidx.core.content.ContextCompat.getColor(a, R.color.xai_mute)
        val chatTab = a.findViewById<android.widget.TextView>(R.id.tabChat).currentTextColor
        val rpTab = a.findViewById<android.widget.TextView>(R.id.tabRoleplay).currentTextColor
        for (c in listOf(chatTab, rpTab)) {
            org.junit.Assert.assertNotEquals(ink, c)
            org.junit.Assert.assertNotEquals(mute, c)
        }
    }

    /** A cancelled swipe with animations on must leave every page (composer included) home. */
    @Test fun swipeCancelWithAnimationsLeavesPagesHome() = withChat { a, chat ->
        Settings.Global.putFloat(a.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        val root = chat.requireView()
        drag(root, -root.width * 0.12f, release = true, stepMs = 120L)
        idle()
        org.junit.Assert.assertTrue(a.findViewById<View>(R.id.tabChat).isSelected)
        org.junit.Assert.assertTrue(pagerShots(a).isEmpty())
        for (id in listOf(R.id.chatFrameView, R.id.composerDock, R.id.composerFade)) {
            org.junit.Assert.assertEquals(0f, a.findViewById<View>(id).translationX, 0.5f)
        }
    }

    /** The bottom bar's pills and chips scroll sideways: a swipe there must never change page. */
    @Test fun swipeOnComposerDoesNotPage() = withChat { a, chat ->
        val root = chat.requireView()
        val bar = a.findViewById<View>(R.id.chatInputContainer)
        val rl = IntArray(2).also { root.getLocationInWindow(it) }
        val bl = IntArray(2).also { bar.getLocationInWindow(it) }
        drag(root, -root.width * 0.4f, release = true, stepMs = 40L, y = (bl[1] - rl[1] + bar.height / 2).toFloat())
        idle()
        org.junit.Assert.assertTrue(a.findViewById<View>(R.id.tabChat).isSelected)
        org.junit.Assert.assertFalse(a.findViewById<View>(R.id.tabRoleplay).isSelected)
        org.junit.Assert.assertTrue(pagerShots(a).isEmpty())
    }

    /** A rebuilt chat view (a screen replaced it) must put the tab underline back under its tab. */
    @Test fun tabUnderlineSurvivesChatViewRebuild() = withChat { a, _ ->
        val before = a.findViewById<View>(R.id.modeTabIndicator).translationX
        org.junit.Assert.assertTrue(before > 0f)
        a.supportFragmentManager.beginTransaction()
            .replace(R.id.fragment_container, LanModelsFragment())
            .addToBackStack(null).commit()
        idle()
        a.supportFragmentManager.popBackStack(); idle()
        org.junit.Assert.assertEquals(before, a.findViewById<View>(R.id.modeTabIndicator).translationX, 1f)
    }

    /** Settings can cover the chat without hiding it; the Roleplay switch must still apply at once. */
    @Test fun roleplaySwitchAppliesImmediately() = withChat { a, _ ->
        val tab = a.findViewById<View>(R.id.tabRoleplay)
        org.junit.Assert.assertEquals(View.VISIBLE, tab.visibility)
        SharedPreferencesHelper(a).setRoleplayEnabled(false); idle()
        org.junit.Assert.assertEquals(View.GONE, tab.visibility)
        SharedPreferencesHelper(a).setRoleplayEnabled(true); idle()
        org.junit.Assert.assertEquals(View.VISIBLE, tab.visibility)
    }

    /** Copy, share, regenerate... only once the reply has landed. */
    @Test fun replyActionsWaitForTheStream() = withChat { a, _ ->
        seedConversation(a); idle()
        val vm = ViewModelProvider(a)[ChatViewModel::class.java]
        val f = ChatViewModel::class.java.getDeclaredField("_chatMessages").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val live = f.get(vm) as MutableLiveData<List<FlexibleMessage>>
        live.value = live.value!! + FlexibleMessage("assistant", JsonPrimitive("Because dot products grow with d."))
        idle()
        val rv = a.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.chatRecyclerView)
        val adapter = rv.adapter as ChatAdapter
        val last = adapter.itemCount - 1
        org.junit.Assert.assertEquals(ChatAdapter.VIEW_TYPE_ASSISTANT, adapter.getItemViewType(last))
        val vh = adapter.onCreateViewHolder(rv, ChatAdapter.VIEW_TYPE_ASSISTANT)
        adapter.replyInFlight = true
        adapter.onBindViewHolder(vh, last)
        // Invisible, not gone: the row's space is held so the finished reply doesn't jump.
        org.junit.Assert.assertEquals(View.INVISIBLE, vh.itemView.findViewById<View>(R.id.aiActionRow).visibility)
        adapter.replyInFlight = false
        adapter.onBindViewHolder(vh, last)
        org.junit.Assert.assertEquals(View.VISIBLE, vh.itemView.findViewById<View>(R.id.aiActionRow).visibility)
        // Message actions are bare 32dp icons, and the images name themselves for TalkBack.
        val d = a.resources.displayMetrics.density
        org.junit.Assert.assertEquals((32 * d + 0.5f).toInt(), vh.itemView.findViewById<View>(R.id.copyButton).layoutParams.width)
        org.junit.Assert.assertNotNull(vh.itemView.findViewById<View>(R.id.generatedImageView).contentDescription)
        org.junit.Assert.assertTrue(vh.itemView.findViewById<View>(R.id.reasoningHeader).minimumHeight >= (44 * d).toInt())
    }

    /** The jump button follows where the end really is, and stays off pages that are not the thread. */
    @Test fun jumpButtonOnlyWhenTheEndIsBelow() = withChat { a, _ ->
        seedConversation(a); idle()
        val vm = ViewModelProvider(a)[ChatViewModel::class.java]
        val f = ChatViewModel::class.java.getDeclaredField("_chatMessages").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val live = f.get(vm) as MutableLiveData<List<FlexibleMessage>>
        val long = (1..40).joinToString("\n\n") { "Line $it of a long answer." }
        val short = live.value!!
        live.value = short + FlexibleMessage("user", JsonPrimitive("More?")) + FlexibleMessage("assistant", JsonPrimitive(long))
        idle()
        val rv = a.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.chatRecyclerView)
        val jump = a.findViewById<View>(R.id.jumpToBottomButton)
        rv.scrollToPosition(0); idle()
        org.junit.Assert.assertTrue("far from the end", jump.isVisible)
        // The tail goes away without a scroll: nothing below, so no button.
        live.value = short.take(1); idle()
        org.junit.Assert.assertFalse("nothing below", jump.isVisible)
        live.value = short + FlexibleMessage("user", JsonPrimitive("More?")) + FlexibleMessage("assistant", JsonPrimitive(long))
        idle()
        rv.scrollToPosition(0); idle()
        org.junit.Assert.assertTrue(jump.isVisible)
        // A tap puts it away at once, not when the glide lands.
        jump.performClick()
        org.junit.Assert.assertFalse("down on tap", jump.isVisible)
        repeat(4) { idle(); org.robolectric.shadows.ShadowLooper.idleMainLooper(800, java.util.concurrent.TimeUnit.MILLISECONDS) }
        org.junit.Assert.assertFalse("landed", rv.canScrollVertically(1))
        org.junit.Assert.assertFalse(jump.isVisible)
    }

    /** A reply's ⋮ opens a compact context menu with Edit (and Read aloud / Instruct where they apply). */
    @Test fun replyMoreMenuDark() = withChat { a, _ ->
        seedConversation(a); idle()
        val rv = a.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.chatRecyclerView)
        val holder = rv.findViewHolderForAdapterPosition(1)!!
        org.junit.Assert.assertEquals(View.GONE, holder.itemView.findViewById<View>(R.id.editButton).visibility)
        val more = holder.itemView.findViewById<View>(R.id.moreActionsButton)
        more.performClick(); idle()
        // The card is the glass layout the labels sit in. Hug the ⋮, not the composer.
        var card: View = a.findViewById<View>(R.id.messageMenuLabel)
        while (card !is GlassLinearLayout) card = card.parent as View
        val labels = (0 until card.childCount).mapNotNull {
            card.getChildAt(it).findViewById<android.widget.TextView>(R.id.messageMenuLabel)?.text?.toString()
        }
        org.junit.Assert.assertTrue(labels.toString(), "Edit" in labels)
        val composer = a.findViewById<View>(R.id.chatInputContainer)
        org.junit.Assert.assertTrue(
            "menu width ${card.width} should be under the composer (${composer.width})",
            card.width > 0 && card.width < composer.width - 40
        )
        val moreLoc = IntArray(2).also { more.getLocationOnScreen(it) }
        val cardLoc = IntArray(2).also { card.getLocationOnScreen(it) }
        org.junit.Assert.assertTrue(
            "menu should open from the ⋮ (more=${moreLoc[0]} card=${cardLoc[0]})",
            kotlin.math.abs(moreLoc[0] - cardLoc[0]) <= card.width
        )
        snap(root(a), "reply_menu_dark")
    }

    /** Thoughts stay folded while the reply streams, and the Thoughts tile hides them outright. */
    @Test fun thinkingStaysFoldedWhileStreaming() = withChat { a, _ ->
        seedConversation(a); idle()
        val rv = a.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.chatRecyclerView)
        val adapter = rv.adapter as ChatAdapter
        val vh = adapter.onCreateViewHolder(rv, ChatAdapter.VIEW_TYPE_ASSISTANT) as ChatAdapter.AssistantViewHolder
        val thinking = FlexibleMessage("assistant", JsonPrimitive(""), reasoning = "Scores grow with d, so scale them.")
        vh.bindTextOnly(thinking)
        org.junit.Assert.assertEquals(View.VISIBLE, vh.itemView.findViewById<View>(R.id.reasoningBlock).visibility)
        org.junit.Assert.assertEquals(View.GONE, vh.itemView.findViewById<View>(R.id.reasoningTextView).visibility)
        adapter.showThinking = false
        vh.bindTextOnly(thinking)
        org.junit.Assert.assertEquals(View.GONE, vh.itemView.findViewById<View>(R.id.reasoningBlock).visibility)
        adapter.showThinking = true
    }

    @Test fun grainMigratesToDrift() {
        org.junit.Assert.assertEquals(AmbientBackgroundView.Style.DRIFT, AmbientBackgroundView.Style.fromKey("grain"))
    }

    @Test fun ambientBackgroundsDark() = withChat { a, _ -> ambientGrid(a, "ambient_backgrounds_dark") }

    @Test @Config(qualifiers = LIGHT)
    fun ambientBackgroundsLight() = withChat { a, _ -> ambientGrid(a, "ambient_backgrounds_light") }

    /** API 31-32 path: static pre-rendered fields and the grain tile. */
    @Test @Config(sdk = [31])
    fun ambientBackgroundsApi31() = withChat { a, _ -> ambientGrid(a, "ambient_backgrounds_api31") }

    /** With animations off the appearance switch is instant and must not crash or leak an overlay. */
    @Test fun themeSwitchWithoutAnimation() = withChat { a, _ ->
        val before = androidx.appcompat.app.AppCompatDelegate.getDefaultNightMode()
        ThemeTransition.apply(a, a.findViewById(R.id.settingsButton), androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO)
        idle()
        // The recreated activity re-applies the saved preference (dark), so only "no crash" is
        // asserted here, plus that nothing was left over the old window.
        val decor = a.window.decorView as android.view.ViewGroup
        org.junit.Assert.assertTrue((0 until decor.childCount).none { decor.getChildAt(it).javaClass.simpleName == "RevealOverlay" })
        androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(before)
    }
}
