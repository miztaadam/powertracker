package com.powertracker.ui

import android.content.Context
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.powertracker.data.AdviceRepository
import com.powertracker.data.AppSettings
import com.powertracker.data.SettingsRepository
import com.powertracker.data.TrainingRepository
import com.powertracker.data.setInjury
import com.powertracker.domain.injury.Joint
import com.powertracker.domain.library.MuscleGroup
import com.powertracker.domain.model.Advice
import com.powertracker.domain.model.AdvicePayload
import com.powertracker.domain.model.AdviceStatus
import com.powertracker.domain.model.AdviceType
import com.powertracker.domain.model.Exercise
import com.powertracker.domain.model.LoggedSet
import com.powertracker.domain.model.PlanItem
import com.powertracker.domain.model.TrainingMode
import com.powertracker.testing.TestDatabase
import com.powertracker.ui.coach.CardDetail
import com.powertracker.ui.coach.CoachViewModel
import com.powertracker.ui.coach.InjuryNote
import com.powertracker.ui.plan.PlanViewModel
import com.powertracker.ui.today.TodayViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * Working around an injury (1.29), in the three view models: a joint marked in Settings is marked on Today and Plan,
 * the coach holds what loads it and offers a way round, and Coach says what in the plan it touches. The story is the
 * web's `Injuries.test.tsx`: Wednesday's squat, bench and leg press, the squat done at 100 x 5 @ 7 three times.
 */
@RunWith(RobolectricTestRunner::class)
class InjuryTest {
    private val today: LocalDate = LocalDate(2026, 11, 11) // a Wednesday

    /** Closes the database after `@After` has stopped the view models, once no query is running. */
    @get:Rule
    val database = TestDatabase()

    private val db get() = database.db
    private lateinit var training: TrainingRepository
    private lateinit var advice: AdviceRepository
    private lateinit var settings: SettingsRepository
    private lateinit var squat: Exercise
    private lateinit var bench: Exercise
    private var legPress = 0L
    private val collectors = CoroutineScope(Dispatchers.Main)
    private val viewModels = mutableListOf<androidx.lifecycle.ViewModel>()
    private val messages = mutableListOf<String>()

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        training = TrainingRepository(db)
        advice = AdviceRepository(db)
        settings = SettingsRepository(context)
        runBlocking {
            settings.update { AppSettings() }
            val exercises = training.exercises().first()
            squat = exercises.first { it.name == "Squat" }
            bench = exercises.first { it.name == "Bench" }
            legPress = training.inTransaction { training.resolveCatalogue("Leg press") }
            training.savePlanItem(PlanItem(0, DayOfWeek.WEDNESDAY, squat.id, sets = 5, reps = 5, targetRpe = 8.0, order = 0))
            training.savePlanItem(PlanItem(0, DayOfWeek.WEDNESDAY, bench.id, sets = 3, reps = 5, targetRpe = 8.0, order = 1))
            training.savePlanItem(PlanItem(0, DayOfWeek.WEDNESDAY, legPress, sets = 3, reps = 10, targetRpe = 8.0, order = 2))
            for (daysAgo in listOf(9, 7, 5)) {
                val session = training.startSession(today.minus(daysAgo, DateTimeUnit.DAY), null, null)
                training.logSet(session, LoggedSet(squat.id, 100.0, 5, 7.0, failed = false, missPoint = null, isTopSet = false))
                training.logSet(session, LoggedSet(bench.id, 80.0, 5, 7.0, failed = false, missPoint = null, isTopSet = false))
            }
        }
    }

    @After
    fun tearDown() {
        collectors.cancel()
        // Nothing of this test may keep reading the database once it is closed.
        for (vm in viewModels) vm.viewModelScope.cancel()
    }

    /** View-model work resumes on the main looper, which Robolectric only runs when asked. */
    private fun await(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition()) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
            check(System.currentTimeMillis() < deadline) { "Timed out waiting for $what" }
        }
    }

    private fun mark(joint: Joint, injured: Boolean = true) = runBlocking { setInjury(settings, advice, joint, injured, today) }

    private fun squatTargets() = runBlocking { advice.all() }
        .filter { it.type == AdviceType.TARGET && (it.payload as AdvicePayload.Target).exerciseId == squat.id }
        .map { (it.payload as AdvicePayload.Target).weightKg }

    // ---- Today ----

    private fun todayVm() = TodayViewModel(training, advice, settings) { today }.also { vm ->
        viewModels += vm
        collectors.launch { vm.state.collect {} }
    }

    private fun item(vm: TodayViewModel, id: Long) = vm.state.value.items.first { it.exercise.id == id }

    /** Holds an insert back while [gate] is set: the coach's pass that makes it is then still running. */
    private class SlowAdvice(db: com.powertracker.data.db.AppDatabase) : AdviceRepository(db) {
        @Volatile var gate: CompletableDeferred<Unit>? = null
        @Volatile var waiting = false

        override suspend fun insert(advice: List<Advice>) {
            gate?.let {
                waiting = true
                it.await()
            }
            super.insert(advice)
        }
    }

    @Test
    fun today_aPassStillRunningWhenTheMarksChange_leavesNoTargetOfItsOwnBehind() {
        val slow = SlowAdvice(db)
        advice = slow
        mark(Joint.KNEE)
        val vm = todayVm()
        await("the held target") { squatTargets() == listOf(100.0) }

        // The knee was a slip of the thumb and the hip was meant: one off and the other on, quickly. The pass for
        // "nothing marked" has worked out five more and is about to store it when the hip is marked.
        val gate = CompletableDeferred<Unit>()
        slow.gate = gate
        mark(Joint.KNEE, false)
        await("the pass for no marks, about to store") { slow.waiting }
        mark(Joint.HIP)
        slow.gate = null
        gate.complete(Unit)

        // The squat loads the hip: its target is the held one, not the five more the earlier pass stored late.
        await("the held target, for the hip") { squatTargets() == listOf(100.0) }
        await("the chip") { (item(vm, squat.id).suggestion?.payload as? AdvicePayload.Target)?.weightKg == 100.0 }
        assertEquals(listOf(Joint.HIP), item(vm, squat.id).injured)
    }

    @Test
    fun today_marksWhatLoadsTheJoint_andItsTargetIsWorkedOutAgainHeld_andAgainWhenTheMarkComesOff() {
        val vm = todayVm()
        await("the three cards") { !vm.state.value.loading && vm.state.value.items.size == 3 }
        // Left alone: five more on the squat, and nothing marked.
        await("the squat's target") { squatTargets() == listOf(105.0) }
        assertEquals(listOf<List<Joint>>(emptyList(), emptyList(), emptyList()), vm.state.value.items.map { it.injured })

        mark(Joint.KNEE)
        await("the marks") { item(vm, squat.id).injured == listOf(Joint.KNEE) }
        assertEquals(listOf(Joint.KNEE), item(vm, legPress).injured)
        assertEquals(emptyList<Joint>(), item(vm, bench.id).injured)
        // Today's open target was forgotten and worked out again, held at last time's weight.
        await("the held target") { squatTargets() == listOf(100.0) }
        await("the chip") { (item(vm, squat.id).suggestion?.payload as? AdvicePayload.Target)?.weightKg == 100.0 }

        mark(Joint.HIP)
        await("both joints") { item(vm, squat.id).injured == listOf(Joint.HIP, Joint.KNEE) }

        mark(Joint.KNEE, false)
        mark(Joint.HIP, false)
        await("no marks") { vm.state.value.items.all { it.injured.isEmpty() } }
        await("five more again") { squatTargets() == listOf(105.0) }
    }

    @Test
    fun aTargetAppliedToday_staysAsItWasApplied_whenAJointIsMarked() {
        val vm = todayVm()
        await("the squat's target") { squatTargets() == listOf(105.0) }
        val open = runBlocking { advice.all() }.first { it.type == AdviceType.TARGET && (it.payload as AdvicePayload.Target).exerciseId == squat.id }
        runBlocking { advice.setStatus(open.id, AdviceStatus.APPLIED) }

        mark(Joint.KNEE)
        await("the marks") { item(vm, squat.id).injured == listOf(Joint.KNEE) }
        repeat(20) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        // The lifter took 105 today: it is not taken back, and no second target is stored beside it.
        assertEquals(listOf(105.0), squatTargets())
        assertEquals(AdviceStatus.APPLIED, runBlocking { advice.all() }.first { it.id == open.id }.status)
    }

    @Test
    fun markingAJointAlreadyMarked_changesNothing() {
        mark(Joint.KNEE)
        runBlocking { advice.insert(listOf(Advice(AdviceType.TARGET, null, today, "kept", 0, AdvicePayload.Target(squat.id, 100.0, 5, 8.0)))) }
        mark(Joint.KNEE)
        assertEquals(listOf(100.0), squatTargets())
        assertEquals(setOf(Joint.KNEE), runBlocking { settings.settings.first() }.injured)
    }

    // ---- Plan ----

    private fun planVm() = PlanViewModel(training, settings) { today }.also { vm ->
        viewModels += vm
        collectors.launch { vm.state.collect {} }
        collectors.launch { vm.messages.collect { messages += it } }
    }

    private fun rows(vm: PlanViewModel) = vm.state.value.sections.flatMap { it.rows }
    private fun planned() = runBlocking {
        val names = training.exercises().first().associate { it.id to it.name }
        training.plan(TrainingMode.POWERLIFTING).first().sortedBy { it.order }.map { Triple(names[it.exerciseId], it.sets, it.reps) }
    }

    @Test
    fun plan_marksTheRow_offersASwapOnlyWhereSomethingAvoidsIt_andTheSwapTakesTheExercisesPlace() {
        val vm = planVm()
        await("the rows") { rows(vm).size == 3 }
        assertTrue(rows(vm).all { it.injured.isEmpty() && it.alternatives.isEmpty() })

        mark(Joint.ANKLE)
        await("the marks") { rows(vm).map { it.injured } == listOf(listOf(Joint.ANKLE), emptyList(), listOf(Joint.ANKLE)) }
        // A main lift is never swapped out; the bench is not touched; the leg press has something that does not bend the ankle.
        assertEquals(emptyList<String>(), rows(vm)[0].alternatives)
        assertEquals(emptyList<String>(), rows(vm)[1].alternatives)
        val offered = rows(vm)[2].alternatives
        assertEquals("Leg extension", offered.first())
        assertTrue("$offered", offered.size <= 3)

        vm.swapAround(rows(vm)[2].item, "Leg extension")
        await("the message") { messages.isNotEmpty() }
        assertEquals(listOf("Swapped Leg press for Leg extension"), messages)
        assertEquals(listOf(Triple("Squat", 5, 5), Triple("Bench", 3, 5), Triple("Leg extension", 3, 10)), planned())
        await("the new row has no mark") { rows(vm).map { it.exerciseName to it.injured } == listOf("Squat" to listOf(Joint.ANKLE), "Bench" to emptyList(), "Leg extension" to emptyList()) }
    }

    @Test
    fun plan_aChoiceThatIsNotOffered_changesNothing_andSaysSo() {
        mark(Joint.ANKLE)
        val vm = planVm()
        await("the rows") { rows(vm).size == 3 }
        val before = planned()

        // It bends the ankle too: never one of the alternatives.
        vm.swapAround(rows(vm)[2].item, "Hack squat")
        await("the message") { messages.isNotEmpty() }
        assertEquals(listOf("Your plan has changed since; nothing was swapped"), messages)
        assertEquals(before, planned())
    }

    // ---- Coach ----

    private fun coachVm() = CoachViewModel(training, advice, settings) { today }.also { vm ->
        viewModels += vm
        collectors.launch { vm.state.collect {} }
        collectors.launch { vm.messages.collect { messages += it } }
    }

    @Test
    fun coach_hasOneNotePerJoint_withWhatInThePlanLoadsIt_andHealedTakesTheMarkOff() {
        mark(Joint.KNEE)
        mark(Joint.NECK)
        mark(Joint.ANKLE)
        val vm = coachVm()
        await("the notes") { !vm.state.value.loading && vm.state.value.injuries.size == 3 }
        assertEquals(
            listOf(
                InjuryNote(Joint.NECK, emptyList(), 0),
                // With the knee marked too, nothing for the quads is left to swap the leg press for.
                InjuryNote(Joint.KNEE, listOf("Squat", "Leg press"), 0),
                InjuryNote(Joint.ANKLE, listOf("Squat", "Leg press"), 0),
            ),
            vm.state.value.injuries,
        )

        vm.healed(Joint.KNEE)
        await("the message") { messages.isNotEmpty() }
        assertEquals(listOf("Knee is no longer marked as injured"), messages)
        assertEquals(setOf(Joint.NECK, Joint.ANKLE), runBlocking { settings.settings.first() }.injured)
        // The ankle alone leaves the leg extension for the leg press.
        await("the notes") { vm.state.value.injuries == listOf(InjuryNote(Joint.NECK, emptyList(), 0), InjuryNote(Joint.ANKLE, listOf("Squat", "Leg press"), 1)) }
    }

    @Test
    fun coach_aStoredCard_isReadAroundTheInjury_andNotShownWithNothingLeftToOffer() {
        // A stuck bench, stored before any mark, offering two exercises that bend the ankle and one that does not.
        runBlocking {
            advice.insert(listOf(Advice(
                AdviceType.SWAP, null, today, "Stuck", 0,
                AdvicePayload.Swap(bench.id, "Bench", MuscleGroup.QUADS, today.minus(22, DateTimeUnit.DAY), listOf("Hack squat", "Leg extension", "Lunge")),
            )))
        }
        val vm = coachVm()
        fun offered() = vm.state.value.cards.map { (it.detail as CardDetail.Swap).payload.alternatives }
        await("the card") { offered() == listOf(listOf("Hack squat", "Leg extension", "Lunge")) }

        mark(Joint.ANKLE)
        await("around the ankle") { offered() == listOf(listOf("Leg extension")) }
        // One that loads the marked joint is refused, whatever the stored card lists.
        val id = vm.state.value.cards.single().advice.id
        val before = planned()
        vm.swap(id, "Hack squat")
        repeat(20) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        assertEquals(before, planned())
        assertEquals(AdviceStatus.OPEN, runBlocking { advice.all() }.single().status)

        mark(Joint.KNEE)
        await("nothing left to offer") { vm.state.value.cards.isEmpty() }
        mark(Joint.KNEE, false)
        mark(Joint.ANKLE, false)
        await("back as it was") { offered() == listOf(listOf("Hack squat", "Leg extension", "Lunge")) }
    }
}
