package com.powertracker.domain.injury

import com.powertracker.domain.library.BodyArea
import com.powertracker.domain.library.Library
import com.powertracker.domain.library.LibraryExercise
import com.powertracker.domain.library.MuscleGroup
import com.powertracker.domain.library.MuscleGroups
import com.powertracker.domain.model.Category
import com.powertracker.domain.model.Exercise
import com.powertracker.domain.model.MainLift

/**
 * A part of the body a lifter can mark as injured (1.29), in the words a lifter uses: the joint, or for the spine the
 * region. New values go last: the names are stored.
 */
enum class Joint(val label: String) {
    NECK("Neck"),
    SHOULDER("Shoulder"),
    ELBOW("Elbow"),
    WRIST("Wrist"),
    LOWER_BACK("Lower back"),
    HIP("Hip"),
    KNEE("Knee"),
    ANKLE("Ankle"),
}

/**
 * Which joints an exercise loads (1.29), so the coach can work around one the lifter has marked as injured: it marks
 * the exercises that load it, holds their weight and offers none of them.
 *
 * **This is the designer's rule, not a sourced one, and it is not medical advice.** It says where an exercise puts
 * load, never that an exercise without the mark is safe for an injury: the apps keep [Library.SAFETY_LINE]'s advice to
 * see a doctor or physiotherapist, and never word it otherwise.
 *
 * How a set is worked out, each step a table below:
 * 1. A main lift or a variation of one takes its lift's set ([LIFTS]): the catalogue lists for those the muscles the
 *    coach trains them for, not everything that moves.
 * 2. Any other exercise starts from the muscle groups it lists ([MUSCLES]): the joints those muscles move. That table
 *    was checked, muscle group by muscle group, against ExRx.net's Joint Articulations pages (which muscles move
 *    which joint) as a search engine summarised them on 2026-11-30; the pages themselves could not be opened from
 *    where this was written, so they are not recorded as a source read.
 * 3. Then what the listed muscles do not say, by the kind of movement the name gives ([PATTERNS]): a press bends the
 *    elbow and pushes through the wrist though only the chest is listed; a row bends the elbow; a squat or a lunge
 *    bends the ankle under load; a loaded squat, a hip hinge and a bent-over row load the lower back; a leg curl
 *    bends the knee and a hip hinge does not.
 * 4. Then the one-offs ([FIXES]).
 *
 * A lifter's own exercise has muscles and a name only, so it gets steps 2 and 3. One whose muscles are in no group and
 * whose name says nothing loads no joint the rule knows of, and is never marked.
 *
 * `docs/library/joints.md` is this rule's answer for every catalogue exercise, written by a test: the place to read and
 * correct it.
 */
object JointLoad {
    private val SQUAT = setOf(Joint.KNEE, Joint.HIP, Joint.ANKLE, Joint.LOWER_BACK)
    private val BENCH = setOf(Joint.SHOULDER, Joint.ELBOW, Joint.WRIST)
    private val DEADLIFT = setOf(Joint.HIP, Joint.KNEE, Joint.LOWER_BACK)
    private val STRICT_PRESS = setOf(Joint.SHOULDER, Joint.ELBOW, Joint.WRIST, Joint.LOWER_BACK)

    /** Step 1: a main lift's joints, for the lift and every variation of it. */
    internal val LIFTS: Map<MainLift, Set<Joint>> = mapOf(
        MainLift.SQUAT to SQUAT, MainLift.BENCH to BENCH, MainLift.DEADLIFT to DEADLIFT, MainLift.STRICT_PRESS to STRICT_PRESS,
    )

    /** Step 2: the joints each muscle group moves. Hamstrings are here for the hip; the knee is a leg curl's (step 3). */
    internal val MUSCLES: Map<MuscleGroup, Set<Joint>> = mapOf(
        MuscleGroup.CHEST to setOf(Joint.SHOULDER),
        MuscleGroup.LATS to setOf(Joint.SHOULDER),
        MuscleGroup.UPPER_BACK to setOf(Joint.SHOULDER),
        MuscleGroup.TRAPS to setOf(Joint.SHOULDER, Joint.NECK),
        MuscleGroup.LOWER_BACK to setOf(Joint.LOWER_BACK),
        MuscleGroup.FRONT_DELTS to setOf(Joint.SHOULDER),
        MuscleGroup.SIDE_DELTS to setOf(Joint.SHOULDER),
        MuscleGroup.REAR_DELTS to setOf(Joint.SHOULDER),
        MuscleGroup.BICEPS to setOf(Joint.ELBOW),
        MuscleGroup.TRICEPS to setOf(Joint.ELBOW),
        MuscleGroup.FOREARMS to setOf(Joint.WRIST),
        MuscleGroup.QUADS to setOf(Joint.KNEE),
        MuscleGroup.HAMSTRINGS to setOf(Joint.HIP),
        MuscleGroup.GLUTES to setOf(Joint.HIP),
        MuscleGroup.ADDUCTORS to setOf(Joint.HIP),
        MuscleGroup.CALVES to setOf(Joint.ANKLE),
        MuscleGroup.ABS to setOf(Joint.LOWER_BACK),
        MuscleGroup.OBLIQUES to setOf(Joint.LOWER_BACK),
    )

    /** What a [Pattern] reads: the name in lower case, the groups its muscles are in, and the catalogue's area if it has one. */
    internal class Subject(val name: String, val groups: Set<MuscleGroup>, val area: BodyArea?) {
        fun has(vararg words: String) = words.any { it in name }
        val upper: Boolean get() = area == BodyArea.CHEST || area == BodyArea.SHOULDERS || area == BodyArea.ARMS ||
            (area == null && groups.any { it in UPPER })
        val legs: Boolean get() = area == BodyArea.QUADS || area == BodyArea.HAMSTRINGS_GLUTES ||
            (area == null && groups.any { it in LEGS })
    }

    private val UPPER = setOf(MuscleGroup.CHEST, MuscleGroup.FRONT_DELTS, MuscleGroup.SIDE_DELTS, MuscleGroup.REAR_DELTS, MuscleGroup.TRICEPS, MuscleGroup.BICEPS)
    private val LEGS = setOf(MuscleGroup.QUADS, MuscleGroup.HAMSTRINGS, MuscleGroup.GLUTES, MuscleGroup.ADDUCTORS)

    /** One line of step 3: where [applies], [add] is loaded as well and [remove] is not, and [why] in a lifter's words. */
    internal class Pattern(val why: String, val add: Set<Joint> = emptySet(), val remove: Set<Joint> = emptySet(), val applies: (Subject) -> Boolean)

    /** A hip hinge: the hips fold and the knees hardly move. */
    private fun hinge(s: Subject) = s.has("rdl", "deadlift", "good morning", "back extension", "kettlebell swing", "reverse hyper")

    /** A squat, lunge or step with the feet on the floor or a plate: the knee and the ankle bend under the load. */
    private fun kneeBend(s: Subject) = s.legs && s.has("squat", "lunge", "step-up", "leg press", "sled push")

    /** Step 3, in order: a later line can take back what an earlier one added. */
    internal val PATTERNS: List<Pattern> = listOf(
        Pattern("A press, push-up or dip straightens the elbow and pushes through the wrist", add = setOf(Joint.ELBOW, Joint.WRIST)) {
            it.upper && it.has("press", "push-up", "dip", "bench") && !it.has("fly")
        },
        Pattern("A row, pull-up or pulldown bends the elbow under the load", add = setOf(Joint.ELBOW)) {
            it.has(" row", "pull-up", "chin-up", "pulldown", "face pull") || it.name == "row"
        },
        Pattern("A straight-arm pulldown or a pullover keeps the elbow still", remove = setOf(Joint.ELBOW)) { it.has("straight-arm", "pullover") },
        Pattern("A curl is held by the wrist", add = setOf(Joint.WRIST)) { MuscleGroup.BICEPS in it.groups && it.has("curl") },
        Pattern("A triceps extension or pushdown is held by the wrist", add = setOf(Joint.WRIST)) {
            MuscleGroup.TRICEPS in it.groups && it.has("extension", "pushdown", "skull crusher", "kickback")
        },
        Pattern("With the arms overhead the shoulder holds the load", add = setOf(Joint.SHOULDER)) { it.has("overhead", "rollout", "waiter") },
        Pattern("A plank rests on the shoulder", add = setOf(Joint.SHOULDER)) { it.has("plank") },
        Pattern("A leg curl bends the knee, and the hip stays still", add = setOf(Joint.KNEE), remove = setOf(Joint.HIP)) {
            it.has("leg curl", "nordic")
        },
        Pattern("A glute-ham raise bends the knee as well as the hip", add = setOf(Joint.KNEE)) { it.has("glute-ham") },
        Pattern("A squat, lunge, step-up or leg press bends the ankle under the load", add = setOf(Joint.ANKLE)) { kneeBend(it) },
        Pattern("A squat or lunge with the weight carried on the body loads the lower back", add = setOf(Joint.LOWER_BACK)) {
            kneeBend(it) && !it.has("leg press", "bodyweight", "single-leg box", "jump", "sled")
        },
        Pattern("A hip hinge loads the lower back", add = setOf(Joint.LOWER_BACK)) { hinge(it) },
        Pattern("A bent-over row is held by the lower back", add = setOf(Joint.LOWER_BACK)) {
            (it.name == "row" || it.has("t-bar row", "rear delt raise")) && !it.has("chest-supported", "seated")
        },
        Pattern("A jump lands on the knee and the ankle", add = setOf(Joint.KNEE, Joint.ANKLE)) { it.has("jump") && it.legs },
        Pattern("A carry hangs from the shoulder", add = setOf(Joint.SHOULDER)) { it.has("carry", "farmer") },
    )

    /** Step 4: the one-offs, by catalogue name: [first] is loaded as well, [second] is not. */
    internal val FIXES: Map<String, Pair<Set<Joint>, Set<Joint>>> = mapOf(
        // The upper back rests on the bench: the shoulder holds nothing.
        "Hip thrust" to (emptySet<Joint>() to setOf(Joint.SHOULDER)),
        // The lats and upper back hold the bar close; the shoulder joint itself only hangs.
        "RDL" to (emptySet<Joint>() to setOf(Joint.SHOULDER)),
        // The bar sits in the crooks of the elbows; the upper back is listed for holding it there.
        "Zercher squat" to (setOf(Joint.ELBOW) to setOf(Joint.SHOULDER)),
        // The bar rests on the hands in the rack position.
        "Front squat" to (setOf(Joint.WRIST) to setOf(Joint.SHOULDER)),
        "Smith front squat" to (setOf(Joint.WRIST) to emptySet()),
        // Lowered to the chin like a bench press: the shoulder moves, though only the triceps are listed.
        "JM press" to (setOf(Joint.SHOULDER) to emptySet()),
        // A leg curl done from a bridge: the hips are held up throughout.
        "Stability ball leg curl" to (setOf(Joint.HIP) to emptySet()),
        // Pressed overhead while standing: the lower back holds the trunk under the load, as on the strict press.
        "Landmine press" to (setOf(Joint.LOWER_BACK) to emptySet()),
        "Kettlebell press" to (setOf(Joint.LOWER_BACK) to emptySet()),
        "One-arm DB press" to (setOf(Joint.LOWER_BACK) to emptySet()),
        // Held at arm's length against the cable's pull.
        "Pallof press" to (setOf(Joint.SHOULDER) to setOf(Joint.ELBOW, Joint.WRIST)),
        "Cable woodchop" to (setOf(Joint.SHOULDER) to emptySet()),
    )

    private val byName: Map<String, Set<Joint>> by lazy { Library.all().associate { Library.normalise(it.name) to work(it.name, it.muscles, it.area, it.parentLift, it.category) } }

    /** The joints the catalogue's [entry] loads. Never empty: a test holds the catalogue to that. */
    fun of(entry: LibraryExercise): Set<Joint> = byName.getValue(Library.normalise(entry.name))

    /**
     * The joints [exercise] loads: a catalogue exercise (built in, found by name) by its entry; a lifter's own by its
     * muscles and its name, which may be none.
     */
    fun of(exercise: Exercise): Set<Joint> =
        (if (exercise.isBuiltIn) byName[Library.normalise(exercise.name)] else null)
            ?: work(exercise.name, exercise.muscles, null, exercise.mainLift, exercise.category)

    /** Whether [exercise] loads any of [injured]. */
    fun loads(exercise: Exercise, injured: Set<Joint>): Boolean = injured.isNotEmpty() && of(exercise).any { it in injured }

    /** The first of [injured], in the enum's order, that [exercise] loads; null when it loads none. For the mark's words. */
    fun loaded(exercise: Exercise, injured: Set<Joint>): List<Joint> = if (injured.isEmpty()) emptyList() else Joint.entries.filter { it in injured && it in of(exercise) }

    private fun liftOf(parent: MainLift?, category: Category): MainLift? = parent ?: when (category) {
        Category.SQUAT -> MainLift.SQUAT
        Category.BENCH -> MainLift.BENCH
        Category.DEADLIFT -> MainLift.DEADLIFT
        Category.STRICT_PRESS -> MainLift.STRICT_PRESS
        else -> null
    }

    private fun work(name: String, muscles: List<String>, area: BodyArea?, parent: MainLift?, category: Category): Set<Joint> {
        val out = LinkedHashSet<Joint>()
        val lift = liftOf(parent, category)
        val groups = muscles.mapNotNullTo(LinkedHashSet()) { MuscleGroups.of(it) }
        if (lift != null) {
            out += LIFTS.getValue(lift)
        } else {
            for (g in groups) out += MUSCLES.getValue(g)
            val subject = Subject(name.lowercase(), groups, area)
            for (p in PATTERNS) if (p.applies(subject)) {
                out += p.add
                out -= p.remove
            }
        }
        FIXES[name]?.let { (add, remove) ->
            out += add
            out -= remove
        }
        return Joint.entries.filterTo(LinkedHashSet()) { it in out }
    }
}
