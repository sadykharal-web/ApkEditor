package com.example.engine

import com.example.model.DebuggerState
import com.example.model.RegisterValue

/**
 * Interactive Dalvik/Smali Step-Debugger Engine.
 * Executes Smali instruction lines step-by-step, tracks live register values (v0..vN, p0..pN),
 * honors breakpoints, evaluates branches, and records an execution trace log.
 */
object SmaliDebuggerEngine {

    fun initialize(smaliLines: List<String>, breakpoints: Set<Int> = emptySet()): DebuggerState {
        val firstExecLine = findNextExecutableLine(smaliLines, 0)
        val initialRegs = linkedMapOf<String, RegisterValue>()
        // Seed p0 as 'this' reference if .registers or .locals is present
        initialRegs["p0"] = RegisterValue("p0", "Ljava/lang/Object;", "this@instance")
        return DebuggerState(
            isRunning = false,
            isPaused = true,
            currentLineIndex = firstExecLine,
            breakpoints = breakpoints,
            registers = initialRegs,
            returnRegister = null,
            traceLog = listOf("[DBG] Attached to method at line ${firstExecLine + 1}"),
            statusText = "Paused at line ${firstExecLine + 1}"
        )
    }

    fun stepOnce(smaliLines: List<String>, state: DebuggerState): DebuggerState {
        if (smaliLines.isEmpty() || state.currentLineIndex >= smaliLines.size) {
            return state.copy(
                isRunning = false,
                isPaused = false,
                statusText = "Execution completed"
            )
        }

        val lineIdx = findNextExecutableLine(smaliLines, state.currentLineIndex)
        if (lineIdx >= smaliLines.size) {
            return state.copy(
                isRunning = false,
                isPaused = false,
                currentLineIndex = smaliLines.size - 1,
                traceLog = state.traceLog + "[DBG] Method reached .end method",
                statusText = "Execution completed"
            )
        }

        val raw = smaliLines[lineIdx].trim().substringBefore('#').trim()
        val regs = state.registers.toMutableMap()
        var returnReg = state.returnRegister
        var nextLine = lineIdx + 1
        var finished = false
        val logEntry: String

        when {
            raw.startsWith("const-string") -> {
                val parts = raw.substringAfter(' ').split(",", limit = 2)
                val reg = parts.getOrNull(0)?.trim().orEmpty()
                val literal = parts.getOrNull(1)?.trim().orEmpty()
                if (reg.isNotEmpty()) {
                    regs[reg] = RegisterValue(reg, "Ljava/lang/String;", literal)
                }
                logEntry = "[$lineIdx] $reg <- $literal"
            }

            raw.startsWith("const/4") || raw.startsWith("const/16") || raw.startsWith("const ") || raw.startsWith("const/high16") -> {
                val parts = raw.substringAfter(' ').split(",", limit = 2)
                val reg = parts.getOrNull(0)?.trim().orEmpty()
                val valStr = parts.getOrNull(1)?.trim().orEmpty()
                if (reg.isNotEmpty()) {
                    regs[reg] = RegisterValue(reg, "I", valStr)
                }
                logEntry = "[$lineIdx] $reg <- $valStr (int)"
            }

            raw.startsWith("move-result") -> {
                val reg = raw.substringAfter(' ').trim()
                val res = returnReg ?: RegisterValue("result", "Ljava/lang/Object;", "obj@0x7f")
                if (reg.isNotEmpty()) {
                    regs[reg] = res.copy(name = reg)
                }
                logEntry = "[$lineIdx] $reg <- result (${res.displayValue})"
            }

            raw.startsWith("move") -> {
                val parts = raw.substringAfter(' ').split(",", limit = 2)
                val dst = parts.getOrNull(0)?.trim().orEmpty()
                val src = parts.getOrNull(1)?.trim().orEmpty()
                val srcVal = regs[src] ?: RegisterValue(src, "?", "<uninitialized>")
                if (dst.isNotEmpty()) {
                    regs[dst] = srcVal.copy(name = dst)
                }
                logEntry = "[$lineIdx] $dst <- $src (${srcVal.displayValue})"
            }

            raw.startsWith("new-instance") -> {
                val parts = raw.substringAfter(' ').split(",", limit = 2)
                val reg = parts.getOrNull(0)?.trim().orEmpty()
                val typeDesc = parts.getOrNull(1)?.trim().orEmpty()
                if (reg.isNotEmpty()) {
                    regs[reg] = RegisterValue(reg, typeDesc, "new ${typeDesc.substringAfterLast('/')}")
                }
                logEntry = "[$lineIdx] $reg <- new $typeDesc"
            }

            raw.startsWith("add-int") || raw.startsWith("sub-int") || raw.startsWith("mul-int") -> {
                val op = raw.substringBefore(' ')
                val parts = raw.substringAfter(' ').split(",").map { it.trim() }
                val dst = parts.getOrNull(0).orEmpty()
                val aVal = parseIntOrReg(parts.getOrNull(1), regs)
                val bVal = parseIntOrReg(parts.getOrNull(2) ?: parts.getOrNull(1), regs)
                val result = when {
                    op.startsWith("add") -> aVal + bVal
                    op.startsWith("sub") -> aVal - bVal
                    else -> aVal * bVal
                }
                if (dst.isNotEmpty()) {
                    regs[dst] = RegisterValue(dst, "I", result.toString())
                }
                logEntry = "[$lineIdx] $op: $dst = $result"
            }

            raw.startsWith("invoke-") -> {
                val target = raw.substringAfter("},").trim()
                val retType = target.substringAfterLast(')', "V")
                returnReg = when (retType) {
                    "V" -> null
                    "Z" -> RegisterValue("result", "Z", "true")
                    "I" -> RegisterValue("result", "I", "0")
                    "Ljava/lang/String;" -> RegisterValue("result", "Ljava/lang/String;", "\"ok\"")
                    else -> RegisterValue("result", retType, "ref@${target.hashCode().toUInt().toString(16).take(4)}")
                }
                logEntry = "[$lineIdx] call $target -> ${returnReg?.displayValue ?: "void"}"
            }

            raw.startsWith("iget") || raw.startsWith("sget") -> {
                val parts = raw.substringAfter(' ').split(",")
                val dst = parts.getOrNull(0)?.trim().orEmpty()
                val field = parts.lastOrNull()?.trim().orEmpty()
                val fType = field.substringAfterLast(':', "Ljava/lang/Object;")
                if (dst.isNotEmpty()) {
                    regs[dst] = RegisterValue(dst, fType, "<field:${field.substringAfterLast("->").substringBefore(':')}>")
                }
                logEntry = "[$lineIdx] read $field into $dst"
            }

            raw.startsWith("return-void") -> {
                finished = true
                logEntry = "[$lineIdx] return-void"
            }

            raw.startsWith("return") -> {
                val reg = raw.substringAfter(' ').trim()
                returnReg = regs[reg] ?: RegisterValue(reg, "?", "0")
                finished = true
                logEntry = "[$lineIdx] return ${returnReg.displayValue}"
            }

            raw.startsWith("if-") -> {
                logEntry = "[$lineIdx] branch $raw (fall-through)"
            }

            else -> {
                logEntry = "[$lineIdx] exec $raw"
            }
        }

        val resolvedNext = if (finished) lineIdx else findNextExecutableLine(smaliLines, nextLine)
        val isDone = finished || resolvedNext >= smaliLines.size

        return state.copy(
            isRunning = false,
            isPaused = !isDone,
            currentLineIndex = resolvedNext.coerceAtMost(maxOf(0, smaliLines.size - 1)),
            registers = regs,
            returnRegister = returnReg,
            traceLog = (state.traceLog + logEntry).takeLast(40),
            statusText = if (isDone) "Returned (${returnReg?.displayValue ?: "void"})" else "Stepped to line ${resolvedNext + 1}"
        )
    }

    fun runUntilBreakpoint(smaliLines: List<String>, initialState: DebuggerState, maxSteps: Int = 64): DebuggerState {
        var current = initialState
        var steps = 0
        while (steps < maxSteps && current.isPaused) {
            current = stepOnce(smaliLines, current)
            steps++
            if (current.currentLineIndex in current.breakpoints) {
                return current.copy(
                    statusText = "Hit breakpoint at line ${current.currentLineIndex + 1}",
                    traceLog = (current.traceLog + "[BRK] Paused at breakpoint line ${current.currentLineIndex + 1}").takeLast(40)
                )
            }
        }
        return current
    }

    private fun parseIntOrReg(token: String?, regs: Map<String, RegisterValue>): Int {
        if (token == null) return 0
        regs[token]?.displayValue?.toIntOrNull()?.let { return it }
        return if (token.startsWith("0x")) {
            token.removePrefix("0x").toIntOrNull(16) ?: 0
        } else {
            token.toIntOrNull() ?: 0
        }
    }

    private fun findNextExecutableLine(lines: List<String>, start: Int): Int {
        var idx = start
        while (idx < lines.size) {
            val t = lines[idx].trim()
            if (t.isNotEmpty() && !t.startsWith(".") && !t.startsWith("#") && !t.startsWith(":")) {
                return idx
            }
            idx++
        }
        return lines.size
    }
}
