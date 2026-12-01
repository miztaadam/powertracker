package com.powertracker.domain.injury

import com.powertracker.domain.Ids
import com.powertracker.domain.coach.BodybuildingCoach
import com.powertracker.domain.coach.CoachSettings
import com.powertracker.domain.coach.Coaching
import com.powertracker.domain.coach.PhysiqueCoach
import com.powertracker.domain.coach.PhysiqueFixtures
import com.powertracker.domain.coach.PhysiqueFixtures.default3
import com.powertracker.domain.coach.PhysiqueFixtures.exercises
import com.powertracker.domain.coach.PhysiqueFixtures.idOf
import com.powertracker.domain.coach.PhysiqueFixtures.item
import com.powertracker.domain.history
import com.powertracker.domain.injury.Joint.ELBOW
import com.powertracker.domain.injury.Joint.KNEE
import com.powertracker.domain.injury.Joint.SHOULDER
import com.powertracker.domain.injury.Joint.WRIST
import com.powertracker.domain.library.Library
import com.powertracker.domain.library.MuscleGroup
import com.powertracker.domain.model.AccessoryPrescription
import com.powertracker.domain.model.Advice
import com.powertracker.domain.model.AdvicePayload
import com.powertracker.domain.model.AdviceType
import com.powertracker.domain.model.CheckIn
import com.powertracker.domain.model.LoggedSession
import com.powertracker.domain.model.LoggedSet
import com.powertracker.domain.model.MainLift
import com.powertracker.domain.model.MissPoint
import com.powertracker.domain.model.NewExercise
import com.powertracker.domain.model.PlanItem
import com.powertracker.domain.model.SetAddition
import com.powertracker.domain.model.Skip
import com.powertracker.domain.model.SkipReason
import com.powertracker.domain.model.TrainingMode.BODYBUILDING
import com.powertracker.domain.model.TrainingMode.POWERLIFTING
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Working around an injury (1.29): what the coach does with the joints marked as injured. */
class InjuryCoachTest {
    private val start = LocalDate(2026, 1, 5) // a Monday, day 0
    private fun day(n: Int): LocalDate = start.plus(n, DateTimeUnit.DAY)
    private val today = day(7)
    private fun settings(vararg injured: Joint) = CoachSettings(injured = injured.toSet())
    private fun Advice.target() = payload as AdvicePayload.Target
    private fun loads(name: String, vararg injured: Joint) = JointLoad.of(Library.find(name)!!).any { it in injured }

    // ---- no increase ----

    private val squatItem = PlanItem(1, DayOfWeek.MONDAY, Ids.SQUAT, 5, 5, 8.0, 0)

    /** Squat 100 x 5 @ 7 on days 0, 2 and 4: left alone, the next target is 105 x 5. */
    private val squats = history(start) { for (d in listOf(0, 2, 4)) session(d) { squat(100.0, 5, rpe = 7.0) } }

    private fun pl(settings: CoachSettings, h: com.powertracker.domain.model.TrainingHistory = squats) =
        Coaching.targetsFor(POWERLIFTING, DayOfWeek.MONDAY, h, listOf(squatItem), settings, today, emptyList(), emptyList()).single()

    @Test
    fun anExerciseThatLoadsAnInjuredJoint_getsNoIncrease_andOneThatDoesNotIsLeftAlone() {
        assertEquals(105.0, pl(settings()).target().weightKg)
        val held = pl(settings(KNEE))
        assertEquals(AdvicePayload.Target(Ids.SQUAT, 100.0, 5, 8.0), held.payload)
        assertEquals("Last time: 100 × 5 @ 7. Coach suggests 100 × 5 @ 8.", held.reason)
        // The squat loads neither the shoulder nor the wrist: an injury there changes nothing about it.
        assertEquals(pl(settings()), pl(settings(SHOULDER, WRIST)))
    }

    @Test
    fun theHoldBlocksIncreasesOnly_aDropAfterAMissStillComes() {
        val missed = history(start) {
            session(0) { squat(100.0, 5, rpe = 7.0) }
            session(2) { squat(100.0, 5, rpe = 7.0) }
            session(4) { squat(100.0, 5, failed = true) }
        }
        assertEquals(95.0, pl(settings(), missed).target().weightKg)
        assertEquals(pl(settings(), missed), pl(settings(KNEE), missed))
    }

    @Test
    fun theHoldLastsWhileTheInjuryIsMarked_howeverManySessionsAreLogged() {
        // A pain skip is released by the next session; an injury is not: it is held until the lifter takes it off.
        val later = history(start) { for (d in listOf(0, 2, 4, 6)) session(d) { squat(100.0, 5, rpe = 7.0) } }
        assertEquals(100.0, pl(settings(KNEE), later).target().weightKg)
        assertEquals(105.0, pl(settings(), later).target().weightKg)
    }

    private val legExtension = idOf("Leg extension")
    private val extensionItem = PlanItem(1, DayOfWeek.MONDAY, legExtension, 3, 8, 8.0, 0, BODYBUILDING, 12)

    /** Leg extension 3 x 12 at 50 kg on days 0 and 4: every set at the top of 8-12, so an increase is earned. */
    private val extensions = PhysiqueFixtures.history(
        listOf(0, 4).map { d -> LoggedSession(d + 1L, day(d), null, null, List(3) { LoggedSet(legExtension, 50.0, 12, 8.0, failed = false, missPoint = null, isTopSet = false) }, BODYBUILDING) },
    )

    private fun bb(settings: CoachSettings) =
        Coaching.targetsFor(BODYBUILDING, DayOfWeek.MONDAY, extensions, listOf(extensionItem), settings, today, emptyList(), emptyList()).single()

    @Test
    fun onTheBodybuildingSide_theWeightRepeats_andTheRepsDoNotStartAgainAtTheLowEnd() {
        assertTrue(bb(settings()).target().weightKg > 50.0)
        assertEquals(50.0, bb(settings(KNEE)).target().weightKg)
        assertEquals(bb(settings()), bb(settings(ELBOW)))
        // Earned and not held: back to the low end at the new weight. Held: one more than last time, capped at the top.
        assertEquals(8, BodybuildingCoach.repsToBeat(extensionItem, extensions, 1, today))
        assertEquals(12, BodybuildingCoach.repsToBeat(extensionItem, extensions, 1, today, injured = setOf(KNEE)))
        assertEquals(8, BodybuildingCoach.repsToBeat(extensionItem, extensions, 1, today, injured = setOf(ELBOW)))
    }

    @Test
    fun held_isAPainSkipOrAnInjuredJoint() {
        val skip = Skip(1, day(5), POWERLIFTING, Ids.SQUAT, null, SkipReason.PAIN)
        assertFalse(Injuries.held(Ids.SQUAT, emptyList(), squats, today, emptySet()))
        assertTrue(Injuries.held(Ids.SQUAT, listOf(skip), squats, today, emptySet()))
        assertTrue(Injuries.held(Ids.SQUAT, emptyList(), squats, today, setOf(KNEE)))
        assertFalse(Injuries.held(Ids.SQUAT, emptyList(), squats, today, setOf(SHOULDER)))
        // An exercise the log does not know is held by nothing.
        assertFalse(Injuries.held(9999, emptyList(), squats, today, setOf(KNEE)))
    }

    // ---- never suggested ----

    @Test
    fun noCandidateLoadsAnInjuredJoint_andTheRestAreThoseThereWereBefore_inTheirOrder() {
        for (plan in listOf(default3, PhysiqueFixtures.default4)) for (group in MuscleGroup.entries) for (joint in Joint.entries) {
            val all = PhysiqueCoach.newExerciseCandidates(group, plan, exercises)
            val around = PhysiqueCoach.newExerciseCandidates(group, plan, exercises, setOf(joint))
            assertEquals(all.filter { joint !in JointLoad.of(it) }, around, "$group around $joint")
        }
        // Hamstrings with a knee marked: the hinges stay, the leg curls go.
        val hamstrings = PhysiqueCoach.newExerciseCandidates(MuscleGroup.HAMSTRINGS, default3, exercises, setOf(KNEE)).map { it.name }
        assertTrue(hamstrings.isNotEmpty() && hamstrings.none { "curl" in it.lowercase() }, "$hamstrings")
        // Triceps with a shoulder marked: pushdowns stay, overhead extensions go.
        val triceps = PhysiqueCoach.newExerciseCandidates(MuscleGroup.TRICEPS, default3, exercises, setOf(SHOULDER)).map { it.name }
        assertTrue(triceps.isNotEmpty() && triceps.none { "overhead" in it.lowercase() || "dip" in it.lowercase() }, "$triceps")
    }

    private fun checkIn(vararg lagging: MuscleGroup) = CheckIn(today, lagging.toSet(), emptySet())

    @Test
    fun aCheckIn_addsNoSetToAnExerciseThatLoadsIt_andNoNewOneThatDoes() {
        for (group in MuscleGroup.entries) for (joint in Joint.entries) {
            val out = PhysiqueCoach.afterCheckIn(checkIn(group), PhysiqueFixtures.history(), default3, today, emptyList(), setOf(joint))
            for (a in out.advice) {
                val p = a.payload as AdvicePayload.MoreWork
                for (add in p.addSets) assertFalse(JointLoad.loads(exercises.getValue(add.exerciseId), setOf(joint)), "$group around $joint: a set on ${add.name}")
                p.newExercise?.let { assertFalse(loads(it.name, joint), "$group around $joint: ${it.name}") }
            }
        }
        // Without an injury a lagging chest gets a set on its presses; with a shoulder marked it gets nothing (every
        // chest exercise loads the shoulder), and a note says why.
        val free = PhysiqueCoach.afterCheckIn(checkIn(MuscleGroup.CHEST), PhysiqueFixtures.history(), default3, today)
        assertTrue((free.advice.single().payload as AdvicePayload.MoreWork).addSets.isNotEmpty())
        val around = PhysiqueCoach.afterCheckIn(checkIn(MuscleGroup.CHEST), PhysiqueFixtures.history(), default3, today, emptyList(), setOf(SHOULDER))
        assertEquals(emptyList(), around.advice)
        assertEquals(listOf(MuscleGroup.CHEST), around.notes.map { it.group })
    }

    @Test
    fun aSelection_leavesOutWhatLoadsIt_theCoachsOwnPickToo() {
        val triceps = AdvicePayload.MoreWork(MuscleGroup.TRICEPS, emptyList(), NewExercise(DayOfWeek.MONDAY, "Cable overhead triceps extension", 3, 8, 12, 8.0), 0, 3)
        val free = PhysiqueCoach.moreWorkChoices(triceps, default3, exercises)
        assertEquals("Cable overhead triceps extension", free.first())
        val around = PhysiqueCoach.moreWorkChoices(triceps, default3, exercises, setOf(SHOULDER))
        assertTrue(around.isNotEmpty() && around.none { loads(it, SHOULDER) }, "$around")
        assertFalse("Cable overhead triceps extension" in around)
        // Applying the card's own pick is still the lifter's to do; a choice that loads the joint is not offered, so adds nothing.
        assertFalse(PhysiqueCoach.applyMoreWork(triceps, default3, exercises, "Cable overhead triceps extension", setOf(SHOULDER)).changed)
        assertTrue(PhysiqueCoach.applyMoreWork(triceps, default3, exercises, around.first(), setOf(SHOULDER)).changed)
    }

    /** Leg extension flat for four weeks on the bodybuilding side: stuck. */
    private fun stuckHistory(): com.powertracker.domain.model.TrainingHistory {
        val now = LocalDate(2026, 11, 14)
        return PhysiqueFixtures.history(
            listOf(27, 17, 6).map { ago -> LoggedSession(ago.toLong(), now.minus(ago, DateTimeUnit.DAY), null, null, List(3) { LoggedSet(legExtension, 50.0, 10, 8.0, failed = false, missPoint = null, isTopSet = false) }, BODYBUILDING) },
        )
    }

    @Test
    fun anExerciseHeldForAnInjury_isNotStuck_andAStuckOnesAlternativesAvoidIt() {
        val now = LocalDate(2026, 11, 14)
        val free = PhysiqueCoach.stuck(stuckHistory(), default3, emptyList(), emptyList(), now)
        assertEquals(listOf("Leg extension"), free.map { (it.payload as AdvicePayload.Swap).name })
        // The knee is marked: the leg extension is held on purpose.
        assertEquals(emptyList(), PhysiqueCoach.stuck(stuckHistory(), default3, emptyList(), emptyList(), now, setOf(KNEE)))
        // The ankle is marked: the leg extension does not load it and is still stuck, but no alternative may.
        val around = PhysiqueCoach.stuck(stuckHistory(), default3, emptyList(), emptyList(), now, setOf(Joint.ANKLE))
        for (a in around) assertTrue((a.payload as AdvicePayload.Swap).alternatives.none { loads(it, Joint.ANKLE) })
        // Through the entry point both apps call, the settings carry it.
        val viaSettings = Coaching.evaluate(BODYBUILDING, stuckHistory(), default3, settings(KNEE), now, emptyList())
        assertTrue(viaSettings.none { it.type == AdviceType.SWAP })
        assertTrue(Coaching.evaluate(BODYBUILDING, stuckHistory(), default3, settings(), now, emptyList()).any { it.type == AdviceType.SWAP })
    }

    @Test
    fun aSkipCardsAlternatives_avoidIt() {
        val now = LocalDate(2026, 11, 14)
        val skip = Skip(1, now, BODYBUILDING, legExtension, null, SkipReason.PAIN)
        val free = Coaching.afterSkip(skip, listOf(skip), PhysiqueFixtures.history(), default3, now, emptyList()).single().payload as AdvicePayload.Skipped
        assertTrue(free.alternatives.isNotEmpty())
        val around = Coaching.afterSkip(skip, listOf(skip), PhysiqueFixtures.history(), default3, now, emptyList(), setOf(Joint.ANKLE, Joint.HIP)).single().payload as AdvicePayload.Skipped
        assertTrue(around.alternatives.none { loads(it, Joint.ANKLE, Joint.HIP) }, "${around.alternatives}")
    }

    // ---- not a stall ----

    /** Bench flat at 100 x 5 for five Mondays: a stall. */
    private val benchFlat = history(start) { for (w in 0 until 5) session(w * 7) { bench(100.0, 5) } }

    @Test
    fun aMainLiftHeldForAnInjury_hasNotStalled() {
        val now = day(28)
        fun bench(settings: CoachSettings) = Coaching.evaluate(POWERLIFTING, benchFlat, emptyList(), settings, now, emptyList()).filter { it.lift == MainLift.BENCH }
        assertEquals(listOf(AdviceType.STALL), bench(settings()).map { it.type })
        assertEquals(emptyList(), bench(settings(SHOULDER)))
        assertEquals(emptyList(), bench(settings(WRIST)))
        // The bench does not load the knee.
        assertEquals(listOf(AdviceType.STALL), bench(settings(KNEE)).map { it.type })
    }

    @Test
    fun aStalledLift_isGivenNoAccessoryThatLoadsAMarkedJoint() {
        val now = day(28)
        // A squat stuck at 140, missed out of the hole: a pause squat, a front squat and a split squat are for that.
        val squatFlat = history(start) { for (w in 0 until 5) session(w * 7) { squat(140.0, 5, miss = MissPoint.FLOOR) } }
        fun stall(settings: CoachSettings) = Coaching.evaluate(POWERLIFTING, squatFlat, emptyList(), settings, now, emptyList())
            .filter { it.type == AdviceType.STALL }
            .map { (it.payload as AdvicePayload.Accessories).items.map { item -> item.exerciseName } }
        assertEquals(listOf(listOf("Pause squat", "Front squat", "Bulgarian split squat")), stall(settings()))
        // The squat does not load the wrist and the front squat's rack does: the squat is not held, and the card is
        // made without the front squat.
        assertTrue(loads("Front squat", WRIST) && WRIST !in JointLoad.LIFTS.getValue(MainLift.SQUAT))
        assertEquals(listOf(listOf("Pause squat", "Bulgarian split squat")), stall(settings(WRIST)))
        // A joint none of them loads changes nothing; one the squat loads holds the squat, so it has not stalled.
        assertEquals(stall(settings()), stall(settings(Joint.NECK)))
        assertEquals(emptyList(), stall(settings(KNEE)))

        // A card made two weeks before the wrist was marked, still open, has the front squat in it: it is not shown
        // while the mark is on, and no second card is made beside it for the lifter to find two of after Healed.
        val earlier = Coaching.evaluate(POWERLIFTING, squatFlat, emptyList(), settings(), now, emptyList()).single { it.type == AdviceType.STALL }.copy(createdAt = day(14))
        assertFalse(Injuries.shows(earlier.payload, emptyMap(), setOf(WRIST)))
        assertEquals(emptyList(), Coaching.evaluate(POWERLIFTING, squatFlat, emptyList(), settings(WRIST), now, listOf(earlier)).filter { it.type == AdviceType.STALL })
    }

    // ---- a way round, and the stored cards ----

    @Test
    fun affected_isEachPlannedExerciseThatLoadsIt_once_inPlanOrder_withTheJointsItLoads() {
        assertEquals(emptyList(), Injuries.affected(default3, exercises, BODYBUILDING, emptySet()))
        val knee = Injuries.affected(default3, exercises, BODYBUILDING, setOf(KNEE))
        assertTrue(knee.isNotEmpty())
        assertEquals(knee.map { it.exercise.id }.distinct(), knee.map { it.exercise.id })
        for (a in knee) assertEquals(listOf(KNEE), a.joints, a.exercise.name)
        val planned = default3.sortedWith(compareBy({ it.weekday }, { it.order })).map { it.exerciseId }.distinct()
        assertEquals(planned.filter { JointLoad.loads(exercises.getValue(it), setOf(KNEE)) }, knee.map { it.exercise.id })
        // The other side's plan is not read.
        assertEquals(emptyList(), Injuries.affected(default3, exercises, POWERLIFTING, setOf(KNEE)))
        // Two joints: each exercise says which of them it loads.
        val both = Injuries.affected(default3, exercises, BODYBUILDING, setOf(KNEE, Joint.HIP))
        assertTrue(both.any { it.joints == listOf(Joint.HIP, KNEE) } && both.any { it.joints == listOf(KNEE) }, "${both.map { it.exercise.name to it.joints }}")
    }

    @Test
    fun alternatives_avoidEveryInjuredJoint_andOneOfThemTakesTheExercisesPlace() {
        val extension = exercises.getValue(legExtension)
        val around = Injuries.alternatives(extension, default3, exercises, BODYBUILDING, setOf(Joint.ANKLE))
        assertTrue(around.isNotEmpty() && around.size <= PhysiqueCoach.ALTERNATIVES && around.none { loads(it, Joint.ANKLE) }, "$around")
        // With the knee marked nothing for the quads is left: every one of them bends the knee.
        assertEquals(emptyList(), Injuries.alternatives(extension, default3, exercises, BODYBUILDING, setOf(KNEE)))
        // A main lift is never swapped out.
        val squat = exercises.getValue(idOf("Squat"))
        assertEquals(emptyList(), Injuries.alternatives(squat, default3 + item(500, DayOfWeek.MONDAY, "Squat", 3, 30), exercises, BODYBUILDING, setOf(Joint.ANKLE)))

        val change = Injuries.swap(extension, around.first(), default3, exercises, BODYBUILDING, setOf(Joint.ANKLE))
        assertTrue(change.changed)
        assertEquals("Swapped Leg extension for ${around.first()}", change.message)
        assertEquals(default3.filter { it.exerciseId == legExtension }, change.removed)
        assertEquals(change.removed.map { it.copy(id = 0, exerciseId = 0) to around.first() }, change.added)
        // A choice that is not one of them (it loads the joint, or was never offered) changes nothing.
        assertFalse(Injuries.swap(extension, "Hack squat", default3, exercises, BODYBUILDING, setOf(Joint.ANKLE)).changed)
    }

    @Test
    fun aStoredCard_isReadAroundTheInjuryWhenItIsDrawn() {
        assertEquals(listOf("Leg extension", "Pec deck"), Injuries.offered(listOf("Leg extension", "Hack squat", "Pec deck"), setOf(Joint.ANKLE)))
        assertEquals(listOf("A name the catalogue does not know"), Injuries.offered(listOf("A name the catalogue does not know"), setOf(KNEE)))
        val press = idOf("DB press")
        val sets = AdvicePayload.MoreWork(MuscleGroup.CHEST, listOf(SetAddition(DayOfWeek.MONDAY, press, "DB press", 3, 4)), null, 6, 7)
        val new = AdvicePayload.MoreWork(MuscleGroup.QUADS, emptyList(), NewExercise(DayOfWeek.MONDAY, "Hack squat", 3, 8, 12, 8.0), 6, 9)
        val swap = AdvicePayload.Swap(legExtension, "Leg extension", MuscleGroup.QUADS, today, listOf("Hack squat", "Leg press"))
        val skipped = AdvicePayload.Skipped(1, legExtension, "Leg extension", SkipReason.PAIN, listOf("Hack squat"))
        for (p in listOf(sets, new, swap, skipped)) assertTrue(Injuries.shows(p, exercises, emptySet()), "$p")
        // A set more on a press, with the shoulder marked: not shown. With the knee marked: shown.
        assertFalse(Injuries.shows(sets, exercises, setOf(SHOULDER)))
        assertTrue(Injuries.shows(sets, exercises, setOf(KNEE)))
        // A new exercise that loads it: shown only while its selection has something else.
        assertFalse(Injuries.shows(new, exercises, setOf(KNEE)))
        assertTrue(Injuries.shows(new, exercises, setOf(KNEE), choices = listOf("Something else")))
        assertTrue(Injuries.shows(new, exercises, setOf(SHOULDER)))
        // A stuck exercise held for the injury, or with no alternative left: not shown.
        assertFalse(Injuries.shows(swap, exercises, setOf(KNEE)))
        assertFalse(Injuries.shows(swap, exercises, setOf(Joint.ANKLE)))
        assertTrue(Injuries.shows(swap, exercises, setOf(SHOULDER)))
        // A skip card says what happened: it stays.
        assertTrue(Injuries.shows(skipped, exercises, setOf(KNEE)))
        // A stalled lift's accessories go into the plan together: one that loads the marked joint keeps the card back,
        // whenever it was made.
        val stalled = AdvicePayload.Accessories(listOf(AccessoryPrescription("Close-grip bench", 3, 3, 5), AccessoryPrescription("Triceps pushdown", 3, 8, 12)))
        assertTrue(Injuries.shows(stalled, exercises, emptySet()))
        assertFalse(Injuries.shows(stalled, exercises, setOf(SHOULDER)))
        assertFalse(Injuries.shows(stalled, exercises, setOf(Joint.ELBOW)))
        assertTrue(Injuries.shows(stalled, exercises, setOf(KNEE)))
        // A weak point is its lift.
        val weak = AdvicePayload.WeakPoint(MainLift.SQUAT, null)
        assertTrue(Injuries.shows(weak, exercises, emptySet()))
        assertFalse(Injuries.shows(weak, exercises, setOf(KNEE)))
        assertTrue(Injuries.shows(weak, exercises, setOf(Joint.NECK)))
        // A deload is about no one exercise.
        assertTrue(Injuries.shows(AdvicePayload.Deload(), exercises, Joint.entries.toSet()))
    }

    @Test
    fun withNothingMarked_everyRuleIsAsItWas() {
        for (group in MuscleGroup.entries) {
            assertEquals(
                PhysiqueCoach.afterCheckIn(checkIn(group), PhysiqueFixtures.history(), default3, today),
                PhysiqueCoach.afterCheckIn(checkIn(group), PhysiqueFixtures.history(), default3, today, emptyList(), emptySet()),
            )
        }
        assertEquals(CoachSettings(), CoachSettings(injured = emptySet()))
    }
}
