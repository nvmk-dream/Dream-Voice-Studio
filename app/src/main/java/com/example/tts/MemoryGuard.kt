package com.example.tts

import android.app.ActivityManager
import android.content.Context
import android.os.Debug

data class MemorySnapshot(
    val systemAvailableMb: Long,
    val systemTotalMb: Long,
    val isSystemLowMemory: Boolean,
    val appHeapUsedMb: Long,
    val appNativeAllocatedMb: Long,
    val estimatedAppTotalMb: Long,
    val budgetLimitMb: Long = 1200L
) {
    val isWithinBudget: Boolean
        get() = estimatedAppTotalMb < budgetLimitMb && !isSystemLowMemory && systemAvailableMb >= 256L
}

object MemoryGuard {
    private const val PEAK_BUDGET_MB = 1200L
    private const val MIN_AVAILABLE_FOR_LONG_BATCH_MB = 384L

    fun snapshot(context: Context): MemorySnapshot {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)

        val runtime = Runtime.getRuntime()
        val jvmUsedMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024L * 1024L)
        val nativeAllocatedMb = Debug.getNativeHeapAllocatedSize() / (1024L * 1024L)
        val pssMb = try {
            val pids = intArrayOf(android.os.Process.myPid())
            val procMem = am.getProcessMemoryInfo(pids)
            (procMem.firstOrNull()?.totalPss ?: 0) / 1024L
        } catch (e: Exception) {
            StudioLog.w("MemoryGuard", "Unable to query process PSS; falling back to heap+native", e)
            jvmUsedMb + nativeAllocatedMb
        }

        val estimatedTotal = maxOf(pssMb, jvmUsedMb + nativeAllocatedMb)
        return MemorySnapshot(
            systemAvailableMb = memInfo.availMem / (1024L * 1024L),
            systemTotalMb = memInfo.totalMem / (1024L * 1024L),
            isSystemLowMemory = memInfo.lowMemory,
            appHeapUsedMb = jvmUsedMb,
            appNativeAllocatedMb = nativeAllocatedMb,
            estimatedAppTotalMb = estimatedTotal,
            budgetLimitMb = PEAK_BUDGET_MB
        )
    }

    fun checkBeforeBatch(context: Context, sentenceCount: Int): Result<MemorySnapshot> {
        val snap = snapshot(context)
        if (snap.isSystemLowMemory) {
            return Result.failure(
                IllegalStateException("சாதன நினைவகம் மிகக் குறைவாக உள்ளது (${snap.systemAvailableMb} MB). பிற செயலிகளை மூடிவிட்டு மீண்டும் முயற்சிக்கவும்.")
            )
        }
        if (snap.estimatedAppTotalMb >= PEAK_BUDGET_MB) {
            return Result.failure(
                IllegalStateException("செயலி நினைவகப் பயன்பாடு 1.2 GB வரம்பை எட்டியுள்ளது (${snap.estimatedAppTotalMb} MB). முதலில் இயந்திரத்தை விடுவிக்கவும்.")
            )
        }
        if (sentenceCount >= 3 && snap.systemAvailableMb < MIN_AVAILABLE_FOR_LONG_BATCH_MB) {
            return Result.failure(
                IllegalStateException("நீண்ட உரை தொகுப்பிற்கு குறைந்தது $MIN_AVAILABLE_FOR_LONG_BATCH_MB MB இலவச RAM தேவை (தற்போது: ${snap.systemAvailableMb} MB).")
            )
        }
        return Result.success(snap)
    }
}
