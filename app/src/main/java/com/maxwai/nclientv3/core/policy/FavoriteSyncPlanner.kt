package com.maxwai.nclientv3.core.policy

object FavoriteSyncPlanner {

    enum class WriteOutcome {
        OK,
        FAILED,
        GONE,
        DISABLED,
        EXPIRED
    }

    data class Plan(
        val toDownload: List<Int>,
        val toUpload: List<Int>,
        val toDeleteLocal: List<Int>,
        val toDeleteRemote: List<Int>
    )

    class Tally {
        var uploaded: Int = 0
            private set
        var removedRemote: Int = 0
            private set
        var dropped: Int = 0
            private set
        var failed: Int = 0
            private set

        fun recordUpload(outcome: WriteOutcome) {
            when (outcome) {
                WriteOutcome.OK -> uploaded++
                WriteOutcome.GONE -> dropped++
                else -> failed++
            }
        }

        fun recordRemoteDelete(outcome: WriteOutcome) {
            if (outcome == WriteOutcome.FAILED) failed++ else removedRemote++
        }
    }

    fun plan(
        remoteIds: Set<Int>,
        localIdsOldestFirst: List<Int>,
        baseline: Set<Int>,
        hasBaseline: Boolean
    ): Plan {
        val toDownload = mutableListOf<Int>()
        val toUpload = mutableListOf<Int>()
        val toDeleteLocal = mutableListOf<Int>()
        val toDeleteRemote = mutableListOf<Int>()

        val localSet = localIdsOldestFirst.toHashSet()
        for (id in remoteIds) {
            if (id in localSet) continue
            if (hasBaseline && id in baseline) toDeleteRemote.add(id)
            else toDownload.add(id)
        }
        for (id in localIdsOldestFirst) {
            if (id in remoteIds) continue
            if (hasBaseline && id in baseline) toDeleteLocal.add(id)
            else toUpload.add(id)
        }
        return Plan(toDownload, toUpload, toDeleteLocal, toDeleteRemote)
    }
}
