package org.happycode.karoo.forumslader.application.health

import io.kotest.core.spec.style.ShouldSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.happycode.karoo.forumslader.domain.ChargeState
import org.happycode.karoo.forumslader.domain.ForumsladerMetrics
import org.happycode.karoo.forumslader.domain.health.BatteryHealthRepository
import org.happycode.karoo.forumslader.domain.health.BatteryHealthSnapshot
import org.happycode.karoo.forumslader.domain.health.BatteryHealthSummary

class RecordBatteryHealthUseCaseTest : ShouldSpec({

    fun createMetrics(
        capacityMah: Int? = 1140,
        cycleCount: Int? = 127,
        socPct: Int? = 85
    ) = ForumsladerMetrics(
        power = ForumsladerMetrics.Power(
            batteryVoltage = 11.8f,
            batteryCurrent = -0.2f,
            consumerCurrent = 0.2f,
            batteryLevelPercentage = socPct,
            chargeState = ChargeState.DISCHARGING,
            dynamoPowerWatts = 0f,
            statusMask = 0,
            fullChargeCapacityMah = capacityMah,
            cycleCount = cycleCount
        ),
        dynamics = ForumsladerMetrics.Dynamics(0f, 0f, 0),
        environment = ForumsladerMetrics.Environment(20f, 0f),
        energy = ForumsladerMetrics.Energy(0.0, 0.0),
        distance = ForumsladerMetrics.Distance(0.0, 0.0, 0.0, 0.0)
    )

    should("load persisted history, prune entries older than 730 days, and emit summary") {
        runTest {
            // given
            val nowMs = 1_000L * RecordBatteryHealthUseCase.MILLIS_PER_DAY
            val expectedCutoff = nowMs - (RecordBatteryHealthUseCase.RETENTION_DAYS * RecordBatteryHealthUseCase.MILLIS_PER_DAY)
            val saved = BatteryHealthSnapshot(nowMs - 10_000L, cycleCount = 40, fullChargeCapacityMah = 1180, socPct = 90)
            val repository = mockk<BatteryHealthRepository>(relaxed = true)
            coEvery { repository.findAll() } returns listOf(saved)

            var emitted: BatteryHealthSummary? = null
            val useCase = RecordBatteryHealthUseCase(
                repository = repository,
                clockMs = { nowMs },
                onSummaryUpdated = { emitted = it }
            )

            // when
            val loaded = useCase.loadHistory()

            // then
            coVerify(exactly = 1) { repository.deleteOlderThan(expectedCutoff) }
            coVerify(exactly = 1) { repository.findAll() }
            loaded.shouldNotBeNull().currentCapacityMah shouldBe 1180
            emitted shouldBe loaded
        }
    }

    should("buffer valid metrics in memory with zero repository writes and ignore invalid readings") {
        runTest {
            // given
            val nowMs = 500L * RecordBatteryHealthUseCase.MILLIS_PER_DAY
            val repository = mockk<BatteryHealthRepository>(relaxed = true)
            var emitted: BatteryHealthSummary? = null
            val useCase = RecordBatteryHealthUseCase(
                repository = repository,
                clockMs = { nowMs },
                onSummaryUpdated = { emitted = it }
            )

            // when: invalid capacity / negative cycle / null soc
            useCase.onMetrics(createMetrics(capacityMah = 0, cycleCount = 10, socPct = 80)).shouldBeNull()
            useCase.onMetrics(createMetrics(capacityMah = 449, cycleCount = 10, socPct = 80)).shouldBeNull()
            useCase.onMetrics(createMetrics(capacityMah = 6001, cycleCount = 10, socPct = 80)).shouldBeNull()
            useCase.onMetrics(createMetrics(capacityMah = 1140, cycleCount = -1, socPct = 80)).shouldBeNull()
            useCase.onMetrics(createMetrics(capacityMah = 1140, cycleCount = 10, socPct = null)).shouldBeNull()

            // and when: valid reading arrives
            val liveSummary = useCase.onMetrics(createMetrics(capacityMah = 1140, cycleCount = 127, socPct = 85))

            // then: zero SQLite writes during 1 Hz telemetry, live summary updated
            coVerify(exactly = 0) { repository.upsertForDay(any(), any()) }
            liveSummary.shouldNotBeNull().currentCapacityMah shouldBe 1140
            emitted shouldBe liveSummary
        }
    }

    should("flush pending snapshot once per UTC day and prune expired records") {
        runTest {
            // given
            val day = 20_000L
            var nowMs = day * RecordBatteryHealthUseCase.MILLIS_PER_DAY + 3_600_000L
            val repository = mockk<BatteryHealthRepository>(relaxed = true)
            coEvery { repository.findAll() } returns emptyList()

            val useCase = RecordBatteryHealthUseCase(
                repository = repository,
                clockMs = { nowMs }
            )
            useCase.onMetrics(createMetrics(capacityMah = 1150, cycleCount = 126, socPct = 80))
            nowMs += 60_000L
            useCase.onMetrics(createMetrics(capacityMah = 1140, cycleCount = 127, socPct = 85))

            // when: first flush persists latest reading for epochDay
            useCase.flush()

            // then
            coVerify(exactly = 1) {
                repository.upsertForDay(
                    day,
                    BatteryHealthSnapshot(
                        timestampEpochMs = nowMs,
                        cycleCount = 127,
                        fullChargeCapacityMah = 1140,
                        socPct = 85
                    )
                )
            }
            coVerify(exactly = 1) {
                repository.deleteOlderThan(nowMs - (RecordBatteryHealthUseCase.RETENTION_DAYS * RecordBatteryHealthUseCase.MILLIS_PER_DAY))
            }

            // when: second flush with no new metrics
            useCase.flush()

            // then: no duplicate write
            coVerify(exactly = 1) { repository.upsertForDay(any(), any()) }
        }
    }

    should("skip duplicate summary emissions and SQLite writes for unchanged same-day capacity and cycle count") {
        runTest {
            // given
            val day = 20_000L
            var nowMs = day * RecordBatteryHealthUseCase.MILLIS_PER_DAY + 3_600_000L
            val repository = mockk<BatteryHealthRepository>(relaxed = true)
            var emissions = 0
            val useCase = RecordBatteryHealthUseCase(
                repository = repository,
                clockMs = { nowMs },
                onSummaryUpdated = { emissions++ }
            )

            useCase.onMetrics(createMetrics(capacityMah = 1140, cycleCount = 127, socPct = 85))
            useCase.flush()

            // when: 1 Hz telemetry repeats on the same day with unchanged capacity and cycle count
            nowMs += 1_000L
            useCase.onMetrics(createMetrics(capacityMah = 1140, cycleCount = 127, socPct = 84))
            nowMs += 1_000L
            useCase.onMetrics(createMetrics(capacityMah = 1140, cycleCount = 127, socPct = 83))
            useCase.flush()

            // then: no extra summary emissions or auto-pause SQLite writes
            emissions shouldBe 1
            coVerify(exactly = 1) { repository.upsertForDay(any(), any()) }

            // when: capacity or cycle count changes later the same day
            nowMs += 60_000L
            val updated = useCase.onMetrics(createMetrics(capacityMah = 1135, cycleCount = 128, socPct = 82))
            useCase.flush()

            // then: updated reading emits and flushes once
            updated.shouldNotBeNull().currentCapacityMah shouldBe 1135
            emissions shouldBe 2
            coVerify(exactly = 2) { repository.upsertForDay(day, any()) }
        }
    }

    should("restore pending snapshot when flush fails so a subsequent flush persists it") {
        runTest {
            // given
            val day = 20_000L
            val nowMs = day * RecordBatteryHealthUseCase.MILLIS_PER_DAY + 3_600_000L
            val repository = mockk<BatteryHealthRepository>(relaxed = true)
            coEvery { repository.upsertForDay(any(), any()) } throws IllegalStateException("disk full") andThen Unit

            val useCase = RecordBatteryHealthUseCase(
                repository = repository,
                clockMs = { nowMs }
            )
            useCase.onMetrics(createMetrics(capacityMah = 1140, cycleCount = 127, socPct = 85))

            // when: first flush fails, second flush retries
            val failed = runCatching { useCase.flush() }
            useCase.flush()

            // then
            failed.isFailure shouldBe true
            coVerify(exactly = 2) { repository.upsertForDay(day, any()) }
        }
    }

    should("preserve loaded history while loadHistory is suspended waiting for repository") {
        runTest {
            // given
            val day1 = 100L
            val day2 = 200L
            val day1Ms = day1 * RecordBatteryHealthUseCase.MILLIS_PER_DAY
            val day2Ms = day2 * RecordBatteryHealthUseCase.MILLIS_PER_DAY
            var nowMs = day2Ms
            val saved = BatteryHealthSnapshot(day1Ms, cycleCount = 10, fullChargeCapacityMah = 1180, socPct = 90)
            val gate = CompletableDeferred<List<BatteryHealthSnapshot>>()
            val repository = mockk<BatteryHealthRepository>(relaxed = true)
            var findCalls = 0
            coEvery { repository.findAll() } coAnswers {
                if (findCalls++ == 0) listOf(saved) else gate.await()
            }

            val useCase = RecordBatteryHealthUseCase(
                repository = repository,
                clockMs = { nowMs }
            )
            useCase.loadHistory()

            // when: second loadHistory suspends while onMetrics arrives for day2
            val reloadJob = async { useCase.loadHistory() }
            yield()
            val duringReload = useCase.onMetrics(createMetrics(capacityMah = 1140, cycleCount = 20, socPct = 85))
            gate.complete(listOf(saved))
            val afterReload = reloadJob.await()

            // then: baseline from day1 was not wiped while findAll was suspended
            duringReload.shouldNotBeNull().baselineCapacityMah shouldBe 1180
            afterReload.shouldNotBeNull().history.size shouldBe 2
        }
    }
})
