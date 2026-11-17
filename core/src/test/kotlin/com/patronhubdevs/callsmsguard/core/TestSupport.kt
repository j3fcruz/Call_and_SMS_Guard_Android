package com.patronhubdevs.callsmsguard.core

import com.patronhubdevs.callsmsguard.core.rules.MatchKind
import com.patronhubdevs.callsmsguard.core.rules.NumberRule
import com.patronhubdevs.callsmsguard.core.rules.RuleAction
import org.junit.Assert.fail

inline fun <reified T : Throwable> expectThrows(block: () -> Unit): T {
    try {
        block()
    } catch (e: Throwable) {
        if (e is T) return e
        throw AssertionError("Expected ${T::class.java.simpleName} but got $e", e)
    }
    fail("Expected ${T::class.java.simpleName} but nothing was thrown")
    throw IllegalStateException()
}

private var nextId = 1L

fun rule(action: RuleAction, kind: MatchKind, pattern: String, label: String? = null) =
    NumberRule(nextId++, action, kind, pattern, label)

fun allowExact(p: String) = rule(RuleAction.ALLOW, MatchKind.EXACT, p)
fun blockExact(p: String) = rule(RuleAction.BLOCK, MatchKind.EXACT, p)
fun allowPrefix(p: String) = rule(RuleAction.ALLOW, MatchKind.PREFIX, p)
fun blockPrefix(p: String) = rule(RuleAction.BLOCK, MatchKind.PREFIX, p)
