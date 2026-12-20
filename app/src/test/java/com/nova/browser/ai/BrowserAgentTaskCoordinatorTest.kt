package com.nova.browser.ai

import com.nova.browser.engine.TabMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class BrowserAgentTaskCoordinatorTest {
    private val targetIdentities = TabMode.values().associateWith { Any() }
    private class FakePlanner(private val planned: BrowserAgentPlan) : BrowserAgentPlanner {
        override fun plan(userInstruction: String, context: BrowserAgentContext): BrowserAgentPlan = planned
    }
    private class RecordingControlApi : BrowserAgentControlApi {
        val executed = Collections.synchronizedList(mutableListOf<BrowserAgentActionType>())
        override fun execute(action: BrowserAgentAction, context: BrowserAgentContext,
            cancellation: BrowserAgentCancellationSignal): BrowserAgentActionResult {
            executed += action.type
            return BrowserAgentActionResult(true, "Executed $action")
        }
    }

    @Test fun privateAndGuestRequireFreshApprovalForEveryStep() {
        for (mode in listOf(TabMode.PRIVATE, TabMode.GUEST)) {
            val api = RecordingControlApi()
            val coordinator = coordinator(api)
            val task = coordinator.startUserTask("Do two things", context(mode))
            val firstGate = coordinator.prepareNextStep(task.id, context(mode))
            assertEquals(BrowserAgentGateStatus.NEEDS_CONFIRMATION, firstGate.status)
            val firstToken = firstGate.confirmationToken
            assertNotNull(firstToken)
            val firstResult = coordinator.approveAndExecute(task.id, firstToken!!, context(mode))
            assertEquals(BrowserAgentGateStatus.ACTION_EXECUTED, firstResult.status)
            assertEquals(listOf(BrowserAgentActionType.SCROLL), api.executed.toList())
            val secondGate = coordinator.prepareNextStep(task.id, context(mode))
            assertEquals(BrowserAgentGateStatus.NEEDS_CONFIRMATION, secondGate.status)
            val secondToken = secondGate.confirmationToken
            assertNotNull(secondToken)
            assertNotEquals(firstToken, secondToken)
            val rejected = coordinator.rejectAndStop(task.id, secondToken!!)
            assertEquals(BrowserAgentGateStatus.CANCELLED, rejected.status)
            assertEquals(BrowserAgentTaskStatus.CANCELLED, coordinator.getTask(task.id)?.status)
            assertEquals(1, api.executed.size)
        }
    }

    @Test fun replansRemainingStepsFromFreshPageObservation() {
        val original = BrowserAgentPlan("Navigate then click", listOf(
            BrowserAgentAction(type = BrowserAgentActionType.NAVIGATE, description = "Open", arguments = mapOf("url" to "https://example.com")),
            BrowserAgentAction(type = BrowserAgentActionType.CLICK, description = "Old target", arguments = mapOf("targetText" to "Old"))))
        var observation = ""
        val planner = object : BrowserAgentPlanner {
            override fun plan(userInstruction: String, context: BrowserAgentContext) = original
            override fun replan(originalInstruction: String, completedActions: List<BrowserAgentAction>, context: BrowserAgentContext,
                latestPageObservation: String, cancellation: AiRequestCancellation): BrowserAgentPlan {
                observation = latestPageObservation
                assertEquals(1, completedActions.size)
                return BrowserAgentPlan("Fresh plan", listOf(BrowserAgentAction(type = BrowserAgentActionType.SCROLL, description = "Scroll")))
            }
        }
        val api = object : BrowserAgentControlApi {
            override fun execute(action: BrowserAgentAction, context: BrowserAgentContext, cancellation: BrowserAgentCancellationSignal) =
                if (action.type == BrowserAgentActionType.EXTRACT_PAGE_TEXT) BrowserAgentActionResult(true, "Observed", mapOf("untrustedPageText" to "Latest page state"))
                else BrowserAgentActionResult(true, "Done")
        }
        val coordinator = BrowserAgentTaskCoordinator(planner, api)
        val task = coordinator.startUserTask("Open and interact", context(TabMode.NORMAL))
        assertEquals(BrowserAgentGateStatus.ACTION_EXECUTED, coordinator.prepareNextStep(task.id, context(TabMode.NORMAL)).status)
        assertEquals("Latest page state", observation)
        assertEquals(BrowserAgentActionType.SCROLL, coordinator.getTask(task.id)?.currentAction?.type)
        assertEquals(1, coordinator.getTask(task.id)?.replanCount)
    }

    @Test fun cancellationStopsProviderRequestDuringDynamicReplanning() {
        val replanStarted = CountDownLatch(1)
        val original = BrowserAgentPlan("Navigate then click", listOf(
            BrowserAgentAction(type = BrowserAgentActionType.NAVIGATE, description = "Open", arguments = mapOf("url" to "https://example.com")),
            BrowserAgentAction(type = BrowserAgentActionType.CLICK, description = "Old target", arguments = mapOf("targetText" to "Old"))
        ))
        val planner = object : BrowserAgentPlanner {
            override fun plan(userInstruction: String, context: BrowserAgentContext) = original
            override fun replan(
                originalInstruction: String,
                completedActions: List<BrowserAgentAction>,
                context: BrowserAgentContext,
                latestPageObservation: String,
                cancellation: AiRequestCancellation
            ): BrowserAgentPlan {
                replanStarted.countDown()
                while (!cancellation.isCancelled) Thread.sleep(5)
                cancellation.throwIfCancelled()
                return BrowserAgentPlan("Should not be accepted", emptyList(), "Cancelled")
            }
        }
        val api = object : BrowserAgentControlApi {
            override fun execute(action: BrowserAgentAction, context: BrowserAgentContext,
                cancellation: BrowserAgentCancellationSignal): BrowserAgentActionResult =
                if (action.type == BrowserAgentActionType.EXTRACT_PAGE_TEXT) {
                    BrowserAgentActionResult(true, "Observed", mapOf("untrustedPageText" to "Fresh page"))
                } else BrowserAgentActionResult(true, "Navigation completed")
        }
        val coordinator = BrowserAgentTaskCoordinator(planner, api)
        val task = coordinator.startUserTask("Open and inspect", context(TabMode.NORMAL))
        val pool = Executors.newSingleThreadExecutor()
        try {
            val running = pool.submit<BrowserAgentStepGate> {
                coordinator.prepareNextStep(task.id, context(TabMode.NORMAL))
            }
            assertTrue(replanStarted.await(2, TimeUnit.SECONDS))
            coordinator.cancelTask(task.id)
            val result = running.get(2, TimeUnit.SECONDS)
            assertEquals(BrowserAgentGateStatus.CANCELLED, result.status)
            assertEquals(BrowserAgentTaskStatus.CANCELLED, coordinator.getTask(task.id)?.status)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun approvalTokenCannotBeReused() {
        val api = RecordingControlApi()
        val coordinator = coordinator(api, oneStepPlan())
        val task = coordinator.startUserTask("Scroll", context(TabMode.PRIVATE))
        val token = coordinator.prepareNextStep(task.id, context(TabMode.PRIVATE)).confirmationToken!!
        coordinator.approveAndExecute(task.id, token, context(TabMode.PRIVATE))
        val replay = coordinator.approveAndExecute(task.id, token, context(TabMode.PRIVATE))
        assertEquals(BrowserAgentGateStatus.INVALID_APPROVAL, replay.status)
        assertEquals(1, api.executed.size)
    }

    @Test fun normalBalancedRoutineActionExecutesWithoutConfirmation() {
        val api = RecordingControlApi()
        val coordinator = coordinator(api, oneStepPlan())
        val task = coordinator.startUserTask("Scroll", context(TabMode.NORMAL))
        val gate = coordinator.prepareNextStep(task.id, context(TabMode.NORMAL))
        assertEquals(BrowserAgentGateStatus.COMPLETED, gate.status)
        assertEquals(listOf(BrowserAgentActionType.SCROLL), api.executed.toList())
    }

    @Test fun cancellationPreventsFurtherActions() {
        val api = RecordingControlApi()
        val coordinator = coordinator(api)
        val task = coordinator.startUserTask("Do two things", context(TabMode.PRIVATE))
        coordinator.prepareNextStep(task.id, context(TabMode.PRIVATE))
        coordinator.cancelTask(task.id)
        val afterCancel = coordinator.prepareNextStep(task.id, context(TabMode.PRIVATE))
        assertEquals(BrowserAgentGateStatus.CANCELLED, afterCancel.status)
        assertEquals(BrowserAgentTaskStatus.CANCELLED, coordinator.getTask(task.id)?.status)
        assertTrue(api.executed.isEmpty())
    }

    @Test fun cancellationSignalCanStopAnInFlightHandler() {
        lateinit var coordinator: BrowserAgentTaskCoordinator
        lateinit var task: BrowserAgentTask
        var handlerObservedCancellation = false
        val api = object : BrowserAgentControlApi {
            override fun execute(action: BrowserAgentAction, context: BrowserAgentContext,
                cancellation: BrowserAgentCancellationSignal): BrowserAgentActionResult {
                coordinator.cancelTask(task.id)
                handlerObservedCancellation = cancellation.isCancelled()
                return BrowserAgentActionResult(true, "Late success")
            }
        }
        coordinator = coordinator(api, oneStepPlan())
        task = coordinator.startUserTask("Scroll", context(TabMode.NORMAL))
        val result = coordinator.prepareNextStep(task.id, context(TabMode.NORMAL))
        assertTrue(handlerObservedCancellation)
        assertEquals(BrowserAgentGateStatus.CANCELLED, result.status)
        assertEquals(BrowserAgentTaskStatus.CANCELLED, coordinator.getTask(task.id)?.status)
    }

    @Test fun changedTabOrEngineFailsClosedBeforeExecution() {
        val api = RecordingControlApi()
        val coordinator = coordinator(api, oneStepPlan())
        val task = coordinator.startUserTask("Scroll", context(TabMode.NORMAL))
        val gate = coordinator.prepareNextStep(task.id, context(TabMode.NORMAL).copy(tabId = "different-tab"))
        assertEquals(BrowserAgentGateStatus.FAILED, gate.status)
        assertTrue(api.executed.isEmpty())
    }

    @Test fun changedEngineObjectFailsClosedEvenWhenCallerClaimsSameEngine() {
        val api = RecordingControlApi()
        val coordinator = coordinator(api, oneStepPlan())
        val task = coordinator.startUserTask("Scroll", context(TabMode.NORMAL))
        val gate = coordinator.prepareNextStep(task.id, context(TabMode.NORMAL).copy(engineIdentity = Any()))
        assertEquals(BrowserAgentGateStatus.FAILED, gate.status)
        assertTrue(api.executed.isEmpty())
    }

    @Test fun completedTaskRemainsCompletedAfterCancellationRequest() {
        val coordinator = coordinator(RecordingControlApi(), oneStepPlan())
        val task = coordinator.startUserTask("Scroll", context(TabMode.NORMAL))
        assertEquals(BrowserAgentGateStatus.COMPLETED,
            coordinator.prepareNextStep(task.id, context(TabMode.NORMAL)).status)
        assertEquals(BrowserAgentTaskStatus.COMPLETED, coordinator.cancelTask(task.id)?.status)
        assertEquals(BrowserAgentGateStatus.COMPLETED,
            coordinator.prepareNextStep(task.id, context(TabMode.NORMAL)).status)
    }

    @Test fun handlerCannotReenterAndExecuteSameStepTwice() {
        lateinit var coordinator: BrowserAgentTaskCoordinator
        lateinit var task: BrowserAgentTask
        var nestedStatus: BrowserAgentGateStatus? = null
        val api = object : BrowserAgentControlApi {
            override fun execute(action: BrowserAgentAction, context: BrowserAgentContext,
                cancellation: BrowserAgentCancellationSignal): BrowserAgentActionResult {
                nestedStatus = coordinator.prepareNextStep(task.id, context).status
                return BrowserAgentActionResult(true, "Done")
            }
        }
        coordinator = coordinator(api, oneStepPlan())
        task = coordinator.startUserTask("Scroll", context(TabMode.NORMAL))
        assertEquals(BrowserAgentGateStatus.COMPLETED,
            coordinator.prepareNextStep(task.id, context(TabMode.NORMAL)).status)
        assertEquals(BrowserAgentGateStatus.ACTION_IN_PROGRESS, nestedStatus)
    }

    @Test fun concurrentApprovalRedemptionExecutesExactlyOnce() {
        val calls = AtomicInteger()
        val api = object : BrowserAgentControlApi {
            override fun execute(action: BrowserAgentAction, context: BrowserAgentContext,
                cancellation: BrowserAgentCancellationSignal): BrowserAgentActionResult {
                calls.incrementAndGet()
                Thread.sleep(30)
                return BrowserAgentActionResult(true, "Done")
            }
        }
        val coordinator = coordinator(api, oneStepPlan())
        val task = coordinator.startUserTask("Scroll", context(TabMode.PRIVATE))
        val token = coordinator.prepareNextStep(task.id, context(TabMode.PRIVATE)).confirmationToken!!
        val ready = CountDownLatch(2)
        val release = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val futures = (1..2).map {
                pool.submit<BrowserAgentStepGate> {
                    ready.countDown()
                    check(release.await(2, TimeUnit.SECONDS))
                    coordinator.approveAndExecute(task.id, token, context(TabMode.PRIVATE))
                }
            }
            assertTrue(ready.await(2, TimeUnit.SECONDS))
            release.countDown()
            val results = futures.map { it.get(3, TimeUnit.SECONDS) }
            assertEquals(1, results.count { it.status == BrowserAgentGateStatus.COMPLETED })
            assertEquals(1, results.count { it.status == BrowserAgentGateStatus.INVALID_APPROVAL })
            assertEquals(1, calls.get())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun taskActionArgumentsAreFrozenAfterPlanning() {
        val mutableArguments = linkedMapOf("url" to "https://example.com")
        val plan = BrowserAgentPlan("Navigate", listOf(
            BrowserAgentAction(type = BrowserAgentActionType.NAVIGATE, description = "Navigate", arguments = mutableArguments)
        ))
        val coordinator = coordinator(RecordingControlApi(), plan)
        val task = coordinator.startUserTask("Open the site", context(TabMode.NORMAL))
        mutableArguments["url"] = "https://attacker.invalid"
        assertEquals("https://example.com", task.steps.single().arguments["url"])
    }




    @Test fun confirmEveryActionPermissionSurvivesDocumentChange() {
        val api = RecordingControlApi()
        val coordinator = BrowserAgentTaskCoordinator(FakePlanner(oneStepPlan()), api)
        val original = context(TabMode.NORMAL).copy(documentGeneration = 20L)
        val task = coordinator.startUserTask(
            "Scroll", original,
            normalPermission = NormalBrowserAgentPermission.CONFIRM_EVERY_ACTION
        )
        // A later caller cannot downgrade the task by passing Balanced.
        val first = coordinator.prepareNextStep(task.id, original, NormalBrowserAgentPermission.BALANCED)
        assertEquals(BrowserAgentGateStatus.NEEDS_CONFIRMATION, first.status)
        val changed = original.copy(documentGeneration = 21L)
        val refreshed = coordinator.approveAndExecute(task.id, first.confirmationToken!!, changed)
        assertEquals(BrowserAgentGateStatus.NEEDS_CONFIRMATION, refreshed.status)
        assertTrue(api.executed.isEmpty())
    }

    @Test fun stricterRuntimePermissionIsRememberedForLaterSteps() {
        val api = RecordingControlApi()
        val plan = BrowserAgentPlan(
            "Two navigations",
            listOf(
                BrowserAgentAction(type = BrowserAgentActionType.NAVIGATE, description = "First"),
                BrowserAgentAction(type = BrowserAgentActionType.NAVIGATE, description = "Second")
            )
        )
        val coordinator = coordinator(api, plan)
        val context = context(TabMode.NORMAL)
        val task = coordinator.startUserTask("Navigate twice", context)

        val first = coordinator.prepareNextStep(task.id, context, NormalBrowserAgentPermission.CONFIRM_EVERY_ACTION)
        assertEquals(BrowserAgentGateStatus.NEEDS_CONFIRMATION, first.status)
        val afterFirstApproval = coordinator.approveAndExecute(task.id, first.confirmationToken!!, context)
        assertEquals(BrowserAgentGateStatus.ACTION_EXECUTED, afterFirstApproval.status)

        val second = coordinator.prepareNextStep(task.id, context, NormalBrowserAgentPermission.BALANCED)
        assertEquals(BrowserAgentGateStatus.NEEDS_CONFIRMATION, second.status)
        assertEquals(1, api.executed.size)
    }

    @Test fun approvalTokenIsInvalidatedWhenTheDocumentChangesAtTheSameTab() {
        val api = RecordingControlApi()
        val coordinator = coordinator(api, oneStepPlan())
        val originalContext = context(TabMode.PRIVATE).copy(documentGeneration = 10L)
        val task = coordinator.startUserTask("Scroll", originalContext)
        val firstGate = coordinator.prepareNextStep(task.id, originalContext)
        val firstToken = firstGate.confirmationToken!!

        val refreshedContext = originalContext.copy(documentGeneration = 11L)
        val refreshedGate = coordinator.approveAndExecute(task.id, firstToken, refreshedContext)
        assertEquals(BrowserAgentGateStatus.NEEDS_CONFIRMATION, refreshedGate.status)
        assertNotEquals(firstToken, refreshedGate.confirmationToken)
        assertTrue(api.executed.isEmpty())

        val completed = coordinator.approveAndExecute(task.id, refreshedGate.confirmationToken!!, refreshedContext)
        assertEquals(BrowserAgentGateStatus.COMPLETED, completed.status)
        assertEquals(1, api.executed.size)
    }

    @Test fun cancellationDoesNotWaitForAnInFlightEngineAction() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val api = object : BrowserAgentControlApi {
            override fun execute(action: BrowserAgentAction, context: BrowserAgentContext,
                cancellation: BrowserAgentCancellationSignal): BrowserAgentActionResult {
                entered.countDown()
                release.await(2, TimeUnit.SECONDS)
                return BrowserAgentActionResult(true, "Action returned")
            }
        }
        val coordinator = coordinator(api, oneStepPlan())
        val task = coordinator.startUserTask("Scroll", context(TabMode.NORMAL))
        val pool = Executors.newSingleThreadExecutor()
        try {
            val running = pool.submit<BrowserAgentStepGate> {
                coordinator.prepareNextStep(task.id, context(TabMode.NORMAL))
            }
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            val startedAt = System.nanoTime()
            coordinator.cancelTask(task.id)
            val cancelMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
            assertTrue("Cancellation should not wait for the browser callback", cancelMillis < 500L)
            release.countDown()
            val result = running.get(2, TimeUnit.SECONDS)
            assertEquals(BrowserAgentGateStatus.CANCELLED, result.status)
            assertEquals(BrowserAgentTaskStatus.CANCELLED, coordinator.getTask(task.id)?.status)
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    @Test fun cancelledPlanningDoesNotCallThePlanner() {
        var plannerCalled = false
        val planner = object : BrowserAgentPlanner {
            override fun plan(userInstruction: String, context: BrowserAgentContext): BrowserAgentPlan {
                plannerCalled = true
                return oneStepPlan()
            }
        }
        val coordinator = BrowserAgentTaskCoordinator(planner, RecordingControlApi())
        val cancellation = AiRequestCancellation().apply { cancel() }
        var cancelled = false
        try {
            coordinator.startUserTask("Scroll", context(TabMode.NORMAL), cancellation = cancellation)
        } catch (_: Exception) {
            cancelled = true
        }
        assertTrue(cancelled)
        assertTrue(!plannerCalled)
    }

    @Test fun retryRunsOnlyWhenActionWasDefinitelyNotStartedAndOnlyOnce() {
        val calls = AtomicInteger()
        val api = object : BrowserAgentControlApi {
            override fun execute(action: BrowserAgentAction, context: BrowserAgentContext,
                cancellation: BrowserAgentCancellationSignal): BrowserAgentActionResult {
                return if (calls.incrementAndGet() == 1) {
                    BrowserAgentActionResult(false, "Dispatch did not start", mapOf("outcome" to "not_started"))
                } else BrowserAgentActionResult(true, "Completed")
            }
        }
        val coordinator = coordinator(api, oneStepPlan())
        val task = coordinator.startUserTask("Scroll", context(TabMode.NORMAL))
        val failed = coordinator.prepareNextStep(task.id, context(TabMode.NORMAL))
        assertEquals(BrowserAgentGateStatus.FAILED, failed.status)
        val retried = coordinator.retryFailedAction(task.id, context(TabMode.NORMAL))
        assertEquals(BrowserAgentGateStatus.COMPLETED, retried.status)
        assertEquals(2, calls.get())
        assertEquals(BrowserAgentGateStatus.FAILED,
            coordinator.retryFailedAction(task.id, context(TabMode.NORMAL)).status)
        assertEquals(2, calls.get())
    }

    @Test fun retryWithUnknownOutcomeIsNeverDispatchedAgain() {
        val calls = AtomicInteger()
        val api = object : BrowserAgentControlApi {
            override fun execute(action: BrowserAgentAction, context: BrowserAgentContext,
                cancellation: BrowserAgentCancellationSignal): BrowserAgentActionResult {
                calls.incrementAndGet()
                return BrowserAgentActionResult(false, "May have run", mapOf("outcome" to "unknown"))
            }
        }
        val coordinator = coordinator(api, oneStepPlan())
        val task = coordinator.startUserTask("Scroll", context(TabMode.NORMAL))
        coordinator.prepareNextStep(task.id, context(TabMode.NORMAL))
        assertEquals(BrowserAgentGateStatus.FAILED,
            coordinator.retryFailedAction(task.id, context(TabMode.NORMAL)).status)
        assertEquals(1, calls.get())
    }

    @Test fun privateRetryRequiresACompletelyFreshApproval() {
        val calls = AtomicInteger()
        val api = object : BrowserAgentControlApi {
            override fun execute(action: BrowserAgentAction, context: BrowserAgentContext,
                cancellation: BrowserAgentCancellationSignal): BrowserAgentActionResult {
                return if (calls.incrementAndGet() == 1) {
                    BrowserAgentActionResult(false, "Not dispatched", mapOf("outcome" to "not_started"))
                } else BrowserAgentActionResult(true, "Completed")
            }
        }
        val coordinator = coordinator(api, oneStepPlan())
        val context = context(TabMode.PRIVATE)
        val task = coordinator.startUserTask("Scroll", context)
        val firstGate = coordinator.prepareNextStep(task.id, context)
        val firstToken = firstGate.confirmationToken!!
        assertEquals(BrowserAgentGateStatus.FAILED,
            coordinator.approveAndExecute(task.id, firstToken, context).status)
        val retryGate = coordinator.retryFailedAction(task.id, context)
        assertEquals(BrowserAgentGateStatus.NEEDS_CONFIRMATION, retryGate.status)
        assertNotEquals(firstToken, retryGate.confirmationToken)
        assertEquals(1, calls.get())
        assertEquals(BrowserAgentGateStatus.COMPLETED,
            coordinator.approveAndExecute(task.id, retryGate.confirmationToken!!, context).status)
        assertEquals(2, calls.get())
    }

    private fun coordinator(api: BrowserAgentControlApi, plan: BrowserAgentPlan = BrowserAgentPlan(
        "Two-step task",
        listOf(
            BrowserAgentAction(type = BrowserAgentActionType.SCROLL, description = "Scroll"),
            BrowserAgentAction(type = BrowserAgentActionType.NAVIGATE, description = "Navigate")
        )
    )) = BrowserAgentTaskCoordinator(FakePlanner(plan), api)

    private fun oneStepPlan() = BrowserAgentPlan(
        "One-step task", listOf(BrowserAgentAction(type = BrowserAgentActionType.SCROLL, description = "Scroll"))
    )
    private fun context(mode: TabMode) = BrowserAgentContext(
        mode, isActiveTab = true, isSameEngine = true,
        tabId = "tab-" + mode.name.lowercase(),
        engineIdentity = targetIdentities.getValue(mode)
    )
}
