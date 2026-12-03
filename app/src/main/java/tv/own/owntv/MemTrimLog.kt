package tv.own.owntv

import android.os.Debug
import android.util.Log

/**
 * Measurement for the cached-process memory work: one line per step of leaving the app, each with the
 * native heap actually allocated (what malloc holds for us) beside what the process has mapped for it.
 * Read with `adb logcat -s MemTrim`. The gap between the two numbers is memory the allocator kept after
 * it was freed; a step that frees something shows as a drop in the first.
 */
internal object MemTrimLog {
    private const val TAG = "MemTrim"

    fun log(step: String) {
        val allocated = Debug.getNativeHeapAllocatedSize() shr 20
        val heap = Debug.getNativeHeapSize() shr 20
        val rt = Runtime.getRuntime()
        val java = (rt.totalMemory() - rt.freeMemory()) shr 20
        Log.i(TAG, "$step: native allocated=${allocated} MB of ${heap} MB, java used=${java} MB")
    }
}
