package com.nova.browser

import android.app.AlertDialog
import android.content.Intent
import android.widget.*
import com.nova.browser.ai.*
import com.nova.browser.engine.*
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebResponse
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Coordinates AI prompts, approval gates, and downloads for an isolated Gecko Activity.
 * The Activity remains the sole owner of its GeckoSession and GeckoRuntime.
 */
internal fun IsolatedGeckoActivity.openAgentPrompt() {
    val activity = this
    if (activeAgentRuntime != null) {
        Toast.makeText(this, "Finish or cancel the current AI task first.", Toast.LENGTH_SHORT).show()
        return
    }
    if (!runtimeStarted || !isAgentSessionAvailable(session ?: return)) {
        Toast.makeText(this, if (guest) "Guest Tor is not ready. AI did not connect." else "Private browser is not ready.", Toast.LENGTH_LONG).show()
        return
    }
    val providerSettings = AiProviderSettings(this)
    val providers = AiProvider.values()
    val providerSpinner = Spinner(this).apply {
        adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, providers.map { it.label })
        setSelection(providers.indexOf(providerSettings.provider()).coerceAtLeast(0))
    }
    val modelInput = EditText(this).apply {
        hint = "Model"
        setSingleLine(true)
        setText(providerSettings.model(providerSettings.provider()))
    }
    var providerSelectionInitialized = false
    providerSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
        override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
            if (!providerSelectionInitialized) {
                providerSelectionInitialized = true
                return
            }
            val selected = providers.getOrElse(position) { AiProvider.PERPLEXITY }
            modelInput.setText(providerSettings.model(selected))
        }
    }
    val promptInput = EditText(this).apply {
        hint = "What should Nova do?"
        minLines = 3
        maxLines = 6
        inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
    }
    val box = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(24, 8, 24, 4)
        addView(providerSpinner)
        addView(modelInput)
        addView(promptInput)
    }
    AlertDialog.Builder(this)
        .setTitle("Nova AI · ${if (guest) "Guest over Tor" else "Private"}")
        .setMessage("Tasks start only when you press Start. Every browser action needs a separate approval in this mode.")
        .setView(box)
        .setNegativeButton("Cancel", null)
        .setPositiveButton("Start") { _, _ ->
            val prompt = promptInput.text.toString().trim().take(4_000)
            if (prompt.isBlank()) {
                Toast.makeText(this, "Enter a browser task first.", Toast.LENGTH_SHORT).show()
                return@setPositiveButton
            }
            val provider = providers.getOrElse(providerSpinner.selectedItemPosition) { providerSettings.provider() }
            if (!providerSettings.save(provider, modelInput.text.toString())) {
                Toast.makeText(this, "Could not save AI provider settings.", Toast.LENGTH_LONG).show()
                return@setPositiveButton
            }
            val credentials = AiCredentialStore(this)
            if (credentials.hasKey(provider)) startAgentTask(prompt)
            else requestProviderKey(provider, prompt)
        }.show()
}

internal fun IsolatedGeckoActivity.requestProviderKey(provider: AiProvider, prompt: String) {
    val keyInput = EditText(this).apply {
        hint = "${provider.label} API key"
        inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        setSingleLine(true)
    }
    AlertDialog.Builder(this)
        .setTitle("Add ${provider.label} API key")
        .setView(keyInput)
        .setNegativeButton("Cancel", null)
        .setPositiveButton("Save and start") { _, _ ->
            val key = keyInput.text.toString().trim().toCharArray()
            try {
                if (key.size < 12) throw IllegalArgumentException("The API key looks too short.")
                AiCredentialStore(this).saveKey(provider, key)
                startAgentTask(prompt)
            } catch (error: Exception) {
                Toast.makeText(this, error.message ?: "Could not save the provider key.", Toast.LENGTH_LONG).show()
            } finally { key.fill('\u0000') }
        }.show()
}

internal fun IsolatedGeckoActivity.startAgentTask(prompt: String) {
    val generation = synchronized(agentStateLock) { ++agentTaskGeneration }
    val runtime = createBrowserAgentRuntime()
    if (runtime == null) {
        Toast.makeText(this, "The isolated browser or its protected route is no longer available.", Toast.LENGTH_LONG).show()
        return
    }
    val cancellation = AiRequestCancellation()
    synchronized(agentStateLock) {
        if (generation != agentTaskGeneration) return
        activeAgentRuntime = runtime
        activeAgentTaskId = null
        activeAgentPlanningCancellation = cancellation
    }
    showAgentProgress("Planning the requested task…")
    agentExecutor.execute {
        try {
            val task = runtime.startUserTask(prompt, cancellation = cancellation)
            val ownsTask = synchronized(agentStateLock) {
                if (generation == agentTaskGeneration && activeAgentRuntime === runtime) { activeAgentTaskId = task.id; true } else false
            }
            if (!ownsTask) { runtime.cancelTask(task.id); return@execute }
            val gate = runtime.prepareNextStep(task.id)
            runOnUiThread { if (isCurrentAgentTask(runtime, generation)) handleAgentGate(runtime, task.id, gate, generation) }
        } catch (error: Exception) {
            runOnUiThread { finishAgent("Could not start the task: ${error.message ?: "AI planning failed."}", runtime, generation) }
        }
    }
}

internal fun IsolatedGeckoActivity.showAgentProgress(message: String) {
    runOnUiThread {
        if (closing || isFinishing || isDestroyed) return@runOnUiThread
        agentProgressDialog?.dismiss()
        val dialog = AlertDialog.Builder(this)
            .setTitle("Nova AI")
            .setMessage(message)
            .setNegativeButton("Cancel") { _, _ -> cancelAgentTask() }
            .create()
        agentProgressDialog = dialog
        dialog.setOnCancelListener { cancelAgentTask() }
        dialog.show()
    }
}

internal fun IsolatedGeckoActivity.cancelAgentTask() {
    synchronized(agentStateLock) { agentTaskGeneration += 1L }
    activeAgentPlanningCancellation?.cancel()
    val runtime = activeAgentRuntime
    val id = activeAgentTaskId
    if (runtime != null && !id.isNullOrBlank()) runtime.cancelTask(id)
    agentProgressDialog?.dismiss()
    agentProgressDialog = null
    activeAgentRuntime = null
    activeAgentTaskId = null
    activeAgentPlanningCancellation = null
    pendingAgentDownload?.let { waiter ->
        waiter.abandon(); runCatching { session?.stop() }
        completeAgentDownload(waiter, BrowserAgentActionResult(false, "The download was cancelled.", mapOf("outcome" to "unknown")))
    }
    pendingExport?.takeIf { it.waiter != null }?.let { export ->
        export.file.delete(); export.waiter?.abandon()
        if (export.waiter != null && pendingAgentDownload === export.waiter)
            completeAgentDownload(export.waiter, BrowserAgentActionResult(false, "The download was cancelled before export.", mapOf("outcome" to "unknown")))
    }
    Toast.makeText(this, "AI task cancelled.", Toast.LENGTH_SHORT).show()
}

internal fun IsolatedGeckoActivity.isCurrentAgentTask(runtime: BrowserAgentRuntime, generation: Long): Boolean = synchronized(agentStateLock) {
    generation == agentTaskGeneration && activeAgentRuntime === runtime
}

internal fun IsolatedGeckoActivity.handleAgentGate(runtime: BrowserAgentRuntime, taskId: String, gate: BrowserAgentStepGate, generation: Long) {
    if (!isCurrentAgentTask(runtime, generation)) return
    if (closing || isFinishing || isDestroyed) {
        runtime.cancelTask(taskId)
        finishAgent("The isolated session is closing.", runtime, generation)
        return
    }
    when (gate.status) {
        BrowserAgentGateStatus.NEEDS_CONFIRMATION -> {
            agentProgressDialog?.dismiss(); agentProgressDialog = null
            val token = gate.confirmationToken
            if (token.isNullOrBlank()) {
                finishAgent("Nova rejected an approval without a valid token.", runtime, generation)
                return
            }
            val completed = AtomicBoolean(false)
            val action = gate.action?.let { pending ->
                buildString {
                    append(pending.type.name.replace('_', ' '))
                    pending.arguments.toSortedMap().forEach { (name, value) ->
                        append("\n").append(name).append(": ").append(value)
                    }
                    pending.description?.takeIf { it.isNotBlank() }?.let { append("\n\nReason: ").append(it.take(400)) }
                }
            } ?: "Run the next browser action"
            AlertDialog.Builder(this)
                .setTitle("Approve browser action?")
                .setMessage("$action\n\nThis action is limited to the current ${mode.name.lowercase()} session.")
                .setPositiveButton("Approve") { _, _ ->
                    if (completed.compareAndSet(false, true) && isCurrentAgentTask(runtime, generation)) {
                        showAgentProgress("Running the approved action…")
                        agentExecutor.execute {
                            val next = runtime.approveAndExecute(taskId, token)
                            runOnUiThread { if (isCurrentAgentTask(runtime, generation)) handleAgentGate(runtime, taskId, next, generation) }
                        }
                    }
                }
                .setNegativeButton("Reject") { _, _ ->
                    if (completed.compareAndSet(false, true) && isCurrentAgentTask(runtime, generation)) {
                        val stopped = runtime.rejectAndStop(taskId, token)
                        finishAgent(stopped.message ?: "Action rejected. The task stopped.", runtime, generation)
                    }
                }
                .setOnCancelListener {
                    if (completed.compareAndSet(false, true) && isCurrentAgentTask(runtime, generation)) {
                        runtime.rejectAndStop(taskId, token)
                        finishAgent("Approval cancelled. The task stopped.", runtime, generation)
                    }
                }.show()
        }
        BrowserAgentGateStatus.ACTION_EXECUTED -> {
            val pageText = gate.result?.details?.get("untrustedPageText")?.take(8_000)
            val step = gate.task?.nextStepIndex ?: 0
            val total = gate.task?.steps?.size ?: 0
            val advance = {
                if (isCurrentAgentTask(runtime, generation)) {
                    showAgentProgress("Completed $step of $total actions. Preparing the next step…")
                    agentExecutor.execute {
                        val next = runtime.prepareNextStep(taskId)
                        runOnUiThread { if (isCurrentAgentTask(runtime, generation)) handleAgentGate(runtime, taskId, next, generation) }
                    }
                }
            }
            if (!pageText.isNullOrBlank()) {
                val content = TextView(this).apply { text = pageText; setTextIsSelectable(true); setPadding(24, 16, 24, 16) }
                AlertDialog.Builder(this).setTitle("Page text · Untrusted website content")
                    .setView(ScrollView(this).apply { addView(content) })
                    .setPositiveButton("Continue") { _, _ -> advance() }
                    .setOnCancelListener { finishAgent("The task was stopped while viewing page text.", runtime, generation) }.show()
            } else advance()
        }
        BrowserAgentGateStatus.COMPLETED -> {
            val message = gate.result?.message ?: "The requested browser task is complete."
            val pageText = gate.result?.details?.get("untrustedPageText")?.take(8_000)
            if (pageText.isNullOrBlank()) finishAgent(message, runtime, generation)
            else {
                val content = TextView(this).apply { text = pageText; setTextIsSelectable(true); setPadding(24, 16, 24, 16) }
                AlertDialog.Builder(this).setTitle("Page text · Untrusted website content")
                    .setView(ScrollView(this).apply { addView(content) })
                    .setPositiveButton("Done") { _, _ -> finishAgent(message, runtime, generation) }
                    .setOnCancelListener { finishAgent("The task was stopped while viewing page text.", runtime, generation) }.show()
            }
        }
        BrowserAgentGateStatus.FAILED -> {
            val result = gate.result
            if (result?.details?.get("outcome") == "not_started" && result.details["retryAllowed"] != "false") {
                agentProgressDialog?.dismiss(); agentProgressDialog = null
                AlertDialog.Builder(this).setTitle("Action did not start")
                    .setMessage("${gate.message ?: result.message}\n\nRetry this action once?")
                    .setPositiveButton("Retry once") { _, _ ->
                        if (isCurrentAgentTask(runtime, generation)) {
                            showAgentProgress("Retrying the action…")
                            agentExecutor.execute {
                                val next = runtime.retryFailedAction(taskId)
                                runOnUiThread { if (isCurrentAgentTask(runtime, generation)) handleAgentGate(runtime, taskId, next, generation) }
                            }
                        }
                    }.setNegativeButton("Stop") { _, _ -> finishAgent("The task was stopped after the failed action.", runtime, generation) }
                    .setOnCancelListener { finishAgent("The task was stopped after the failed action.", runtime, generation) }.show()
            } else finishAgent(gate.message ?: result?.message ?: "The task failed safely.", runtime, generation)
        }
        BrowserAgentGateStatus.CANCELLED -> finishAgent("The task was cancelled. No further actions will run.", runtime, generation)
        BrowserAgentGateStatus.INVALID_APPROVAL -> finishAgent("The approval expired or was invalid. No action was run.", runtime, generation)
        BrowserAgentGateStatus.ACTION_IN_PROGRESS -> finishAgent("Nova stopped because another action is still running.", runtime, generation)
        BrowserAgentGateStatus.NEEDS_CLARIFICATION -> finishAgent(gate.message ?: "Nova needs more information before continuing.", runtime, generation)
    }
}

internal fun IsolatedGeckoActivity.finishAgent(message: String, owner: BrowserAgentRuntime? = null, generation: Long? = null) {
    synchronized(agentStateLock) {
        if (owner != null && (activeAgentRuntime !== owner || generation != agentTaskGeneration)) return
        if (owner != null) agentTaskGeneration += 1L
        agentProgressDialog?.dismiss(); agentProgressDialog = null
        activeAgentPlanningCancellation = null
        activeAgentRuntime = null
        activeAgentTaskId = null
    }
    if (!closing && !isFinishing && !isDestroyed) {
        status.text = if (guest) "Guest · Tor" else "Private · Direct"
        Toast.makeText(this, message.take(500), Toast.LENGTH_LONG).show()
    }
}

internal fun IsolatedGeckoActivity.downloadThroughIsolatedRoute(
    url: String,
    title: String,
    cancellation: BrowserAgentCancellationSignal
): BrowserAgentActionResult {
    validateAgentDownloadUrl(url)?.let { return BrowserAgentActionResult(false, it, mapOf("outcome" to "not_started")) }
    val waiter = PendingAgentDownload(url, title.ifBlank { "Nova download" }, cancellation)
    val startLatch = CountDownLatch(1)
    runOnUiThread {
        val activeSession = session
        when {
            activeSession == null || !isAgentSessionAvailable(activeSession) -> {
                waiter.result.set(BrowserAgentActionResult(false, "The isolated browser or its protected route is unavailable.", mapOf("outcome" to "not_started")))
                waiter.latch.countDown()
            }
            pendingAgentDownload != null -> {
                waiter.result.set(BrowserAgentActionResult(false, "Another isolated agent download is already active.", mapOf("outcome" to "not_started")))
                waiter.latch.countDown()
            }
            cancellation.isCancelled() || !waiter.active.get() -> {
                waiter.result.set(BrowserAgentActionResult(false, "The download was cancelled before it started.", mapOf("outcome" to "not_started")))
                waiter.latch.countDown()
            }
            else -> {
                pendingAgentDownload = waiter
                web.isEnabled = false
                try {
                    val future = downloadExecutor.submit {
                        try {
                            val payload = fetchAgentDownload(waiter)
                            runOnUiThread {
                                if (!waiter.active.get() || pendingAgentDownload !== waiter) {
                                    payload.file.delete()
                                } else if (closing || isFinishing || isDestroyed) {
                                    payload.file.delete()
                                    completeAgentDownload(waiter, BrowserAgentActionResult(false, "The isolated session closed before export.", mapOf("outcome" to "unknown")))
                                } else {
                                    promptExport(payload.file, payload.mimeType, payload.displayName, waiter) { saved ->
                                        completeAgentDownload(waiter, if (saved && waiter.active.get())
                                            BrowserAgentActionResult(true, "The file was exported through the isolated download route.")
                                        else BrowserAgentActionResult(false, "The file export was cancelled or the task was stopped. The temporary copy was discarded.", mapOf("outcome" to "unknown")))
                                    }
                                }
                            }
                        } catch (error: Exception) {
                            runOnUiThread {
                                if (pendingAgentDownload === waiter) completeAgentDownload(waiter,
                                    BrowserAgentActionResult(false, error.message ?: "The isolated download failed safely.", mapOf("outcome" to "unknown")))
                            }
                        }
                    }
                    waiter.copyTask.set(future)
                    if (!waiter.active.get()) waiter.copyTask.getAndSet(null)?.cancel(true)
                } catch (_: java.util.concurrent.RejectedExecutionException) {
                    completeAgentDownload(waiter, BrowserAgentActionResult(false, "Nova could not queue the isolated download.", mapOf("outcome" to "not_started")))
                }
            }
        }
        startLatch.countDown()
    }
    if (!startLatch.await(10, TimeUnit.SECONDS)) {
        waiter.abandon()
        return BrowserAgentActionResult(false, "The isolated download could not be started in time.", mapOf("outcome" to "unknown"))
    }
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(150)
    while (!waiter.latch.await(250, TimeUnit.MILLISECONDS)) {
        if (cancellation.isCancelled() || System.nanoTime() >= deadline) {
            waiter.abandon()
            runOnUiThread {
                if (pendingAgentDownload === waiter) {
                    pendingAgentDownload = null
                    web.isEnabled = true
                }
                pendingExport?.takeIf { it.waiter === waiter }?.file?.delete()
            }
            return BrowserAgentActionResult(false,
                if (cancellation.isCancelled()) "The isolated download was cancelled. Any unfinished transfer was stopped."
                else "The isolated download timed out. Any unfinished transfer was stopped; check the selected destination before retrying.",
                mapOf("outcome" to "unknown"))
        }
    }
    return waiter.result.get() ?: BrowserAgentActionResult(false, "Nova received no isolated download result.", mapOf("outcome" to "unknown"))
}

internal fun IsolatedGeckoActivity.fetchAgentDownload(waiter: PendingAgentDownload): AgentDownloadPayload =
    isolatedDownloadClient.fetch(waiter)

internal fun IsolatedGeckoActivity.validateAgentDownloadUrl(value: String): String? = isolatedDownloadClient.validateUrl(value)

internal fun IsolatedGeckoActivity.handleExternalResponse(response: WebResponse) {
    val body = response.body ?: return
    if (pendingAgentDownload != null) {
        body.close()
        return
    }
    val responseUrl = response.uri.orEmpty()
    BrowserAgentDownloadUrlPolicy.rejectionReason(responseUrl)?.let { reason ->
        body.close()
        runOnUiThread { Toast.makeText(this, reason, Toast.LENGTH_LONG).show() }
        return
    }
    val mimeType = response.headers.entries.firstOrNull { it.key.equals("Content-Type", true) }?.value
        ?.substringBefore(';')?.trim()?.takeIf { it.contains('/') } ?: "application/octet-stream"
    val fallbackName = runCatching { URI(responseUrl).path.substringAfterLast('/').takeIf { it.isNotBlank() } }.getOrNull() ?: "download"
    val displayName = IsolatedGeckoDownloadPolicy.sanitizeDisplayName(fallbackName)
    val folder = File(isolatedProfileDir ?: cacheDir, "downloads").apply { mkdirs() }
    val temp = File(folder, "${UUID.randomUUID()}-$displayName")
    downloadExecutor.execute {
        val copied = runCatching {
            body.use { input -> FileOutputStream(temp).buffered().use { output ->
                val buffer = ByteArray(8 * 1024); var total = 0L
                while (true) {
                    if (Thread.currentThread().isInterrupted) throw java.io.IOException("The download was interrupted.")
                    val count = input.read(buffer); if (count < 0) break
                    total += count
                    require(total <= IsolatedGeckoDownloadPolicy.MAX_DOWNLOAD_BYTES) { "The file exceeds the isolated download limit (250 MB)." }
                    output.write(buffer, 0, count)
                }
            } }
        }
        runOnUiThread {
            if (closing || isFinishing || isDestroyed) { temp.delete(); return@runOnUiThread }
            if (copied.isFailure) {
                temp.delete()
                Toast.makeText(this, copied.exceptionOrNull()?.message ?: "The file could not be saved temporarily.", Toast.LENGTH_LONG).show()
            } else promptExport(temp, mimeType, displayName) { saved ->
                if (saved) Toast.makeText(this, "File saved from the isolated browser.", Toast.LENGTH_SHORT).show()
            }
        }
    }
}

internal fun IsolatedGeckoActivity.promptExport(file: File, mimeType: String, displayName: String, waiter: PendingAgentDownload? = null, onComplete: (Boolean) -> Unit) {
    if (pendingExport != null) {
        file.delete()
        onComplete(false)
        return
    }
    if (waiter != null && (!waiter.active.get() || pendingAgentDownload !== waiter)) { file.delete(); onComplete(false); return }
    pendingExport = IsolatedGeckoActivity.PendingExport(file, mimeType, displayName, waiter, onComplete)
    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        type = mimeType
        putExtra(Intent.EXTRA_TITLE, displayName)
    }
    runCatching { startActivityForResult(intent, IsolatedGeckoActivity.REQUEST_SAVE_ISOLATED_DOWNLOAD) }.onFailure {
        pendingExport = null
        file.delete()
        onComplete(false)
        Toast.makeText(this, "Could not open the file-save dialog.", Toast.LENGTH_LONG).show()
    }
}

internal fun IsolatedGeckoActivity.completeAgentDownload(waiter: PendingAgentDownload, result: BrowserAgentActionResult) {
    if (pendingAgentDownload === waiter) { pendingAgentDownload = null; web.isEnabled = true }
    if (!result.succeeded) waiter.abandon()
    waiter.result.set(result)
    waiter.latch.countDown()
}

    internal fun IsolatedGeckoActivity.handleDownloadActivityResult(resultCode: Int, data: Intent?) {
        val export = pendingExport ?: return
        pendingExport = null
        if (export.waiter != null && (!export.waiter.active.get() || pendingAgentDownload !== export.waiter)) {
            export.file.delete(); return
        }
        val destination = if (resultCode == android.app.Activity.RESULT_OK) data?.data else null
        if (destination == null) {
            export.file.delete()
            export.onComplete(false)
            return
        }
        val transferFuture = downloadExecutor.submit {
            val saved = runCatching {
                require(export.waiter?.active?.get() != false && !Thread.currentThread().isInterrupted) { "The download was cancelled." }
                val outputStream = contentResolver.openOutputStream(destination)
                    ?: throw IllegalStateException("The selected destination could not be opened.")
                export.waiter?.exportOutput?.set(outputStream)
                if (export.waiter?.active?.get() == false || Thread.currentThread().isInterrupted) {
                    export.waiter?.exportOutput?.compareAndSet(outputStream, null)
                    outputStream.close()
                    throw IllegalStateException("The download was cancelled.")
                }
                try {
                    outputStream.use { output -> export.file.inputStream().buffered().use { input ->
                        val buffer = ByteArray(8 * 1024); var total = 0L
                        while (true) {
                            require(export.waiter?.active?.get() != false && !Thread.currentThread().isInterrupted) { "The download was cancelled." }
                            val count = input.read(buffer); if (count < 0) break
                            total += count; require(total <= IsolatedGeckoDownloadPolicy.MAX_DOWNLOAD_BYTES) { "The file exceeds the isolated download limit." }
                            output.write(buffer, 0, count)
                        }
                    } }
                } finally { export.waiter?.exportOutput?.compareAndSet(outputStream, null) }
            }.isSuccess
            export.file.delete()
            if (!saved) runCatching { contentResolver.delete(destination, null, null) }
            runOnUiThread { export.onComplete(saved && export.waiter?.active?.get() != false) }
        }
        export.waiter?.exportTask?.set(transferFuture)
        if (export.waiter?.active?.get() == false) export.waiter.exportTask.getAndSet(null)?.cancel(true)
    }
