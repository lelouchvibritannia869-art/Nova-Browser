package com.nova.browser

import org.json.JSONObject
import org.mozilla.javascript.Context
import org.mozilla.javascript.Scriptable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Nova2048EngineTest {
    private fun board(vararg values: Int) = List(16) { values.getOrElse(it) { 0 } }

    private fun runGame(initial: List<Int>, direction: String): JSONObject {
        val context = Context.enter()
        try {
            context.optimizationLevel = -1
            val scope = context.initStandardObjects()
            context.evaluateString(scope, Nova2048Engine.SCRIPT, "nova-2048.js", 1, null)
            val encoded = context.evaluateString(
                scope,
                "(function(){var game=Nova2048Engine.create(${initial.joinToString(prefix = "[", postfix = "]")},function(){return 0;});return JSON.stringify(game.move('$direction'));})()",
                "game-test.js", 1, null
            ) as String
            return JSONObject(encoded)
        } finally {
            Context.exit()
        }
    }

    private fun actual(result: JSONObject): List<Int> {
        val array = result.getJSONArray("board")
        return List(array.length()) { array.getInt(it) }
    }

    @Test fun allFourDirectionsMoveTilesAndSpawnPredictably() {
        assertEquals(board(2, 2), actual(runGame(board(0, 2), "left")))
        assertEquals(board(2, 0, 0, 2), actual(runGame(board(2), "right")))
        val up = actual(runGame(board(0, 0, 0, 0, 2), "up"))
        assertEquals(2, up[0]); assertEquals(2, up[1])
        val down = actual(runGame(board(2), "down"))
        assertEquals(2, down[12]); assertEquals(2, down[0])
    }

    @Test fun mergesAwardCorrectScoreAndEqualTilesMergeOnlyOncePerMove() {
        val result = runGame(board(2, 2, 2, 2), "left")
        assertEquals(8, result.getInt("score"))
        assertEquals(8, result.getInt("gained"))
        assertEquals(board(4, 4, 2), actual(result))
    }

    @Test fun unchangedMoveDoesNotSpawnOrChangeScore() {
        val initial = board(2, 4, 8, 16, 4, 8, 16, 2, 8, 16, 2, 4, 16, 2, 4, 8)
        val result = runGame(initial, "left")
        assertFalse(result.getBoolean("changed"))
        assertEquals(0, result.getInt("score"))
        assertEquals(initial, actual(result))
        assertTrue(result.getBoolean("gameOver"))
    }

    @Test fun fullBoardWithoutAdjacentMatchesIsGameOver() {
        val context = Context.enter()
        try {
            context.optimizationLevel = -1
            val scope: Scriptable = context.initStandardObjects()
            context.evaluateString(scope, Nova2048Engine.SCRIPT, "nova-2048.js", 1, null)
            val over = context.evaluateString(
                scope,
                "Nova2048Engine.create([2,4,8,16,4,8,16,2,8,16,2,4,16,2,4,8]).isGameOver()",
                "game-over-test.js", 1, null
            ) as Boolean
            assertTrue(over)
        } finally {
            Context.exit()
        }
    }
}
