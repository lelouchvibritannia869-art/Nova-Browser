package com.nova.browser.ai

import com.nova.browser.engine.TabMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserAgentTaskCoordinatorTest {
    private class FakePlanner(private val planned: BrowserAgentPlan) : BrowserAgentPlanner {
        override fun plan(userInstruction: String, context: BrowserAgentContext): BrowserAgentPlan = planned
    }
    private class RecordingControlApi : BrowserAgentControlApi {
        val executed = mutableListOf<BrowserAgentActionType>()
        override fun execute(
            action: BrowserAgentAction,
            context: BrowserAgentContext,
            cancellation: BrowserAgentCancellationSignal
        ): BrowserAgentActionResult {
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
            assertEquals(listOf(BrowserAgentActionType.SCROLL), api.executed)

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
        assertEquals(listOf(BrowserAgentActionType.SCROLL), api.executed)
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
            override fun execute(
                action: BrowserAgentAction,
                context: BrowserAgentContext,
                cancellation: BrowserAgentCancellationSignal
            ): BrowserAgentActionResult {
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
        val gate = coordinator.prepareNextStep(
            task.id, BrowserAgentContext(TabMode.NORMAL, isActiveTab = false, isSameEngine = true)
        )
        assertEquals(BrowserAgentGateStatus.FAILED, gate.status)
        assertTrue(api.executed.isEmpty())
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
    private fun context(mode: TabMode) = BrowserAgentContext(mode, isActiveTab = true, isSameEngine = true)
}
