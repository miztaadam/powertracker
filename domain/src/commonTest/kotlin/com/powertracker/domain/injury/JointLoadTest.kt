package com.powertracker.domain.injury

import com.powertracker.domain.injury.Joint.ANKLE
import com.powertracker.domain.injury.Joint.ELBOW
import com.powertracker.domain.injury.Joint.HIP
import com.powertracker.domain.injury.Joint.KNEE
import com.powertracker.domain.injury.Joint.LOWER_BACK
import com.powertracker.domain.injury.Joint.NECK
import com.powertracker.domain.injury.Joint.SHOULDER
import com.powertracker.domain.injury.Joint.WRIST
import com.powertracker.domain.library.BodyArea
import com.powertracker.domain.library.Library
import com.powertracker.domain.model.Category
import com.powertracker.domain.model.Exercise
import com.powertracker.domain.model.MainLift
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Which joints an exercise loads (1.29): the rule's four steps, and the whole catalogue held to it. */
class JointLoadTest {
    private fun joints(name: String): Set<Joint> = JointLoad.of(requireNotNull(Library.find(name)) { "no '$name' in the catalogue" })

    private fun own(name: String, vararg muscles: String, category: Category = Category.ACCESSORY, parent: MainLift? = null) =
        Exercise(900, name, category, parent, muscles.toList(), isBuiltIn = false)

    @Test
    fun everyCatalogueExercise_loadsAtLeastOneJoint() {
        for (e in Library.all()) assertTrue(JointLoad.of(e).isNotEmpty(), "${e.name} loads no joint")
    }

    @Test
    fun aMainLiftAndEveryVariationOfIt_takeTheLiftsJoints_butForTheOneOffs() {
        assertEquals(setOf(LOWER_BACK, HIP, KNEE, ANKLE), joints("Squat"))
        assertEquals(setOf(SHOULDER, ELBOW, WRIST), joints("Bench"))
        assertEquals(setOf(LOWER_BACK, HIP, KNEE), joints("Deadlift"))
        assertEquals(setOf(SHOULDER, ELBOW, WRIST, LOWER_BACK), joints("Strict press"))
        val oneOffs = JointLoad.FIXES.keys
        for (e in Library.all().filter { it.area == BodyArea.MAIN_LIFTS && it.name !in oneOffs }) {
            val lift = e.parentLift ?: MainLift.entries.first { it.name == e.category.name }
            assertEquals(JointLoad.LIFTS.getValue(lift), JointLoad.of(e), e.name)
        }
        // A variation lists the muscles the coach trains it for, not everything that moves: a close-grip bench (triceps)
        // is still a bench press, and a pin squat (upper back, trunk) still a squat.
        assertEquals(joints("Bench"), joints("Close-grip bench"))
        assertEquals(joints("Squat"), joints("Pin squat"))
        // The bar rests on the hands.
        assertEquals(joints("Squat") + WRIST, joints("Front squat"))
    }

    @Test
    fun anAccessory_startsFromItsMuscles() {
        assertEquals(setOf(SHOULDER), joints("Lateral raise"))
        assertEquals(setOf(SHOULDER), joints("Pec deck"))
        assertEquals(setOf(KNEE), joints("Leg extension"))
        assertEquals(setOf(HIP), joints("Machine hip abduction"))
        assertEquals(setOf(ANKLE), joints("Seated calf raise"))
        assertEquals(setOf(LOWER_BACK), joints("Floor crunch"))
        assertEquals(setOf(NECK, SHOULDER), joints("Barbell shrug"))
        assertEquals(setOf(WRIST), joints("Wrist curl"))
    }

    @Test
    fun aPress_addsTheElbowAndTheWrist_aFlyDoesNot() {
        // Only the chest and front delts are listed for the DB press.
        assertEquals(setOf(SHOULDER, ELBOW, WRIST), joints("DB press"))
        assertEquals(setOf(SHOULDER, ELBOW, WRIST), joints("Push-up"))
        assertEquals(setOf(SHOULDER, ELBOW, WRIST), joints("Chest dip"))
        assertEquals(setOf(SHOULDER, ELBOW, WRIST), joints("Machine shoulder press"))
        for (fly in listOf("DB fly", "Cable crossover", "Incline bench cable fly", "Seated cable fly")) assertEquals(setOf(SHOULDER), joints(fly), fly)
        // A leg press is no press of the arms.
        assertEquals(setOf(HIP, KNEE, ANKLE), joints("Leg press"))
    }

    @Test
    fun aRowOrAPull_addsTheElbow_andABentOverOneTheLowerBack() {
        assertEquals(setOf(SHOULDER, ELBOW), joints("Seated cable row"))
        assertEquals(setOf(SHOULDER, ELBOW), joints("Pull-up"))
        assertEquals(setOf(SHOULDER, ELBOW), joints("Face pull"))
        assertEquals(setOf(SHOULDER), joints("Straight-arm pulldown"))
        assertEquals(setOf(SHOULDER), joints("DB pullover"))
        assertEquals(setOf(SHOULDER, ELBOW, LOWER_BACK), joints("Row"))
        assertEquals(setOf(SHOULDER, ELBOW, LOWER_BACK), joints("T-bar row"))
        assertEquals(setOf(SHOULDER, ELBOW), joints("Chest-supported T-bar row"))
        assertEquals(setOf(SHOULDER, LOWER_BACK), joints("Rear delt raise"))
        assertEquals(setOf(SHOULDER), joints("Seated rear delt raise"))
    }

    @Test
    fun armWork_isTheElbowAndTheWrist_andOverheadTheShoulderToo() {
        assertEquals(setOf(ELBOW, WRIST), joints("Curl"))
        assertEquals(setOf(ELBOW, WRIST), joints("Triceps pushdown"))
        assertEquals(setOf(ELBOW, WRIST), joints("Skull crusher"))
        assertEquals(setOf(SHOULDER, ELBOW, WRIST), joints("Cable overhead triceps extension"))
        assertEquals(setOf(SHOULDER, ELBOW, WRIST), joints("JM press"))
    }

    @Test
    fun legWork_theKneeBendsOnASquatAndACurl_theHipOnAHinge() {
        assertEquals(setOf(LOWER_BACK, HIP, KNEE, ANKLE), joints("Goblet squat"))
        assertEquals(setOf(LOWER_BACK, HIP, KNEE, ANKLE), joints("Bulgarian split squat"))
        assertEquals(setOf(HIP, KNEE, ANKLE), joints("Bodyweight squat"))
        assertEquals(setOf(HIP, KNEE, ANKLE), joints("Jump squat"))
        // A hinge: the hip and the lower back, not the knee, though the hamstrings cross it.
        for (hinge in listOf("RDL", "Stiff-leg deadlift", "Good morning", "Kettlebell swing", "Back extension")) assertEquals(setOf(LOWER_BACK, HIP), joints(hinge), hinge)
        // A leg curl: the knee, not the hip.
        for (curl in listOf("Lying leg curl", "Seated leg curl", "Nordic curl")) assertEquals(setOf(KNEE), joints(curl), curl)
        assertEquals(setOf(HIP, KNEE), joints("Glute-ham raise"))
        assertEquals(setOf(HIP, KNEE), joints("Stability ball leg curl"))
        // The upper back rests on the bench.
        assertEquals(setOf(HIP), joints("Hip thrust"))
        assertEquals(setOf(ELBOW, LOWER_BACK, HIP, KNEE, ANKLE), joints("Zercher squat"))
    }

    @Test
    fun coreWork_isTheLowerBack_andHeldOnOrFromTheArmsTheShoulderToo() {
        assertEquals(setOf(SHOULDER, LOWER_BACK), joints("Front plank"))
        assertEquals(setOf(SHOULDER, LOWER_BACK), joints("Ab wheel rollout"))
        assertEquals(setOf(SHOULDER, LOWER_BACK), joints("Pallof press"))
        assertEquals(setOf(SHOULDER, WRIST, LOWER_BACK), joints("Farmer's walk"))
    }

    @Test
    fun aLiftersOwnExercise_isJudgedByItsMusclesAndItsName() {
        assertEquals(setOf(SHOULDER, ELBOW), JointLoad.of(own("Garage row", "Lats")))
        assertEquals(setOf(SHOULDER, ELBOW, WRIST), JointLoad.of(own("Log press", "Front delts")))
        assertEquals(setOf(KNEE), JointLoad.of(own("Sissy thing", "Quads")))
        assertEquals(setOf(LOWER_BACK, HIP, KNEE, ANKLE), JointLoad.of(own("Belt squat", "Quads", "Glutes")))
        // Its own variation of a main lift takes the lift's joints, whatever muscles it names.
        assertEquals(JointLoad.LIFTS.getValue(MainLift.BENCH), JointLoad.of(own("Slingshot bench", "Triceps", category = Category.VARIATION, parent = MainLift.BENCH)))
        // Muscles in no group and a name that says nothing: no joint the rule knows of.
        assertEquals(emptySet(), JointLoad.of(own("Mobility flow", "Whole body")))
        // One that shares a catalogue name is still the lifter's own: its own muscles decide.
        assertEquals(setOf(KNEE), JointLoad.of(own("Lateral raise", "Quads")))
    }

    @Test
    fun aCatalogueRow_isReadByItsEntry_whateverMusclesTheRowHolds() {
        val row = Exercise(5, "Lateral raise", Category.ACCESSORY, null, emptyList(), isBuiltIn = true)
        assertEquals(setOf(SHOULDER), JointLoad.of(row))
    }

    @Test
    fun loads_isWhetherAnInjuredJointIsAmongThem() {
        val press = Exercise(1, "DB press", Category.ACCESSORY, null, listOf("Pecs"), isBuiltIn = true)
        assertTrue(JointLoad.loads(press, setOf(WRIST)))
        assertTrue(JointLoad.loads(press, setOf(KNEE, SHOULDER)))
        assertFalse(JointLoad.loads(press, setOf(KNEE, HIP)))
        assertFalse(JointLoad.loads(press, emptySet()))
        // In the enum's order, for the mark's words.
        assertEquals(listOf(SHOULDER, WRIST), JointLoad.loaded(press, setOf(WRIST, KNEE, SHOULDER)))
        assertEquals(emptyList(), JointLoad.loaded(press, emptySet()))
    }

    @Test
    fun everyJoint_leavesExercisesForEveryBodyAreaItDoesNotOwn() {
        // Working around a joint must leave something to do: for each joint, most areas keep at least one accessory.
        for (j in Joint.entries) {
            val free = Library.all().filter { it.category == Category.ACCESSORY && j !in JointLoad.of(it) }.map { it.area }.toSet()
            assertTrue(free.size >= 5, "$j leaves accessories only in $free")
        }
    }
}
