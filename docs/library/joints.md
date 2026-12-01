# Which joints each exercise loads

Generated from `Library.all()` and `JointLoad` by `JointsDocTest`. Do not edit by hand: correct the rule in
`domain/src/commonMain/kotlin/com/powertracker/domain/injury/JointLoad.kt`, then regenerate with
`./gradlew :domain:jvmTest --tests '*JointsDocTest*' -Pjoints.update=true`.

When a body part is marked as injured, the app marks every exercise that has it in this table, holds its weight
and offers none of them. **This is the designer's rule, not a sourced one and not medical advice.** An exercise
without a mark is not thereby safe for an injury: check with a doctor or physiotherapist.

## How many exercises load each joint

| Joint | Exercises | Of 225 |
|---|---|---|
| Neck | 3 | 1 % |
| Shoulder | 111 | 49 % |
| Elbow | 95 | 42 % |
| Wrist | 75 | 33 % |
| Lower back | 68 | 30 % |
| Hip | 66 | 29 % |
| Knee | 50 | 22 % |
| Ankle | 43 | 19 % |

## The rule

1. A main lift and every variation of it take the lift's joints:

   - Squat: lower back, hip, knee, ankle
   - Bench: shoulder, elbow, wrist
   - Deadlift: lower back, hip, knee
   - Strict press: shoulder, elbow, wrist, lower back

2. Any other exercise starts from the muscles it lists:

   - Chest: shoulder
   - Lats: shoulder
   - Upper back: shoulder
   - Traps: neck, shoulder
   - Lower back: lower back
   - Front delts: shoulder
   - Side delts: shoulder
   - Rear delts: shoulder
   - Biceps: elbow
   - Triceps: elbow
   - Forearms: wrist
   - Quads: knee
   - Hamstrings: hip
   - Glutes: hip
   - Adductors: hip
   - Calves: ankle
   - Abs: lower back
   - Obliques: lower back

3. Then, by the kind of movement its name gives, in this order:

   - A press, push-up or dip straightens the elbow and pushes through the wrist: adds elbow, wrist.
   - A row, pull-up or pulldown bends the elbow under the load: adds elbow.
   - A straight-arm pulldown or a pullover keeps the elbow still: takes off elbow.
   - A curl is held by the wrist: adds wrist.
   - A triceps extension or pushdown is held by the wrist: adds wrist.
   - With the arms overhead the shoulder holds the load: adds shoulder.
   - A plank rests on the shoulder: adds shoulder.
   - A leg curl bends the knee, and the hip stays still: adds knee, takes off hip.
   - A glute-ham raise bends the knee as well as the hip: adds knee.
   - A squat, lunge, step-up or leg press bends the ankle under the load: adds ankle.
   - A squat or lunge with the weight carried on the body loads the lower back: adds lower back.
   - A hip hinge loads the lower back: adds lower back.
   - A bent-over row is held by the lower back: adds lower back.
   - A jump lands on the knee and the ankle: adds knee, ankle.
   - A carry hangs from the shoulder: adds shoulder.

4. Then these one-offs:

   - Hip thrust: takes off shoulder.
   - RDL: takes off shoulder.
   - Zercher squat: adds elbow, takes off shoulder.
   - Front squat: adds wrist, takes off shoulder.
   - Smith front squat: adds wrist.
   - JM press: adds shoulder.
   - Stability ball leg curl: adds hip.
   - Landmine press: adds lower back.
   - Kettlebell press: adds lower back.
   - One-arm DB press: adds lower back.
   - Pallof press: adds shoulder, takes off elbow, wrist.
   - Cable woodchop: adds shoulder.

## Main lifts

| Exercise | Muscles listed | Joints loaded |
|---|---|---|
| Barbell floor press | Pecs, Triceps | shoulder, elbow, wrist |
| Bench | Pecs, Triceps, Front delts | shoulder, elbow, wrist |
| Block pull | Glutes, Upper back | lower back, hip, knee |
| Board press | Triceps | shoulder, elbow, wrist |
| Box squat | Glutes, Hips | lower back, hip, knee, ankle |
| Close-grip bench | Triceps | shoulder, elbow, wrist |
| Deadlift | Hamstrings, Glutes, Lats | lower back, hip, knee |
| Deficit deadlift | Quads, Lats, Position | lower back, hip, knee |
| Front squat | Quads, Glutes, Upper back, Trunk | wrist, lower back, hip, knee, ankle |
| High-bar squat | Quads, Glutes | lower back, hip, knee, ankle |
| Larsen press | Pecs, Triceps | shoulder, elbow, wrist |
| Long-pause bench | Pecs, Front delts | shoulder, elbow, wrist |
| Pause squat | Quads, Glutes | lower back, hip, knee, ankle |
| Paused deadlift | Quads, Lats, Position | lower back, hip, knee |
| Paused deadlift at the knee | Hamstrings, Lats | lower back, hip, knee |
| Pin press | Pecs, Triceps | shoulder, elbow, wrist |
| Pin squat | Upper back, Trunk | lower back, hip, knee, ankle |
| Safety-bar squat | Upper back, Trunk | lower back, hip, knee, ankle |
| Spoto press | Pecs, Front delts | shoulder, elbow, wrist |
| Squat | Quads, Glutes | lower back, hip, knee, ankle |
| Strict press | Front delts, Side delts, Triceps | shoulder, elbow, wrist, lower back |
| Sumo deadlift | Glutes, Adductors, Quads | lower back, hip, knee |
| Tempo squat | Quads, Glutes | lower back, hip, knee, ankle |
| Trap-bar deadlift | Glutes, Quads, Adductors | lower back, hip, knee |
| Wide-grip bench | Pecs, Front delts | shoulder, elbow, wrist |

## Chest

| Exercise | Muscles listed | Joints loaded |
|---|---|---|
| Archer push-up | Pecs, Front delts, Triceps | shoulder, elbow, wrist |
| Assisted dip | Pecs, Front delts, Triceps | shoulder, elbow, wrist |
| Cable chest press | Pecs, Front delts, Triceps | shoulder, elbow, wrist |
| Cable crossover | Pecs, Front delts | shoulder |
| Chest dip | Pecs, Front delts, Triceps | shoulder, elbow, wrist |
| Clap push-up | Pecs, Front delts, Triceps | shoulder, elbow, wrist |
| DB fly | Pecs, Front delts | shoulder |
| DB press | Pecs, Front delts | shoulder, elbow, wrist |
| Decline bench press | Pecs, Front delts, Triceps | shoulder, elbow, wrist |
| Decline DB fly | Pecs, Front delts | shoulder |
| Decline DB press | Pecs, Front delts, Triceps | shoulder, elbow, wrist |
| Decline machine press | Pecs, Front delts, Triceps | shoulder, elbow, wrist |
| Decline push-up | Pecs, Front delts, Triceps | shoulder, elbow, wrist |
| Incline bench cable fly | Pecs, Front delts | shoulder |
| Incline bench press | Pecs, Front delts, Triceps | shoulder, elbow, wrist |
| Incline DB fly | Pecs, Front delts | shoulder |
| Incline DB press | Pecs, Front delts, Triceps | shoulder, elbow, wrist |
| Incline machine press | Pecs, Front delts, Triceps | shoulder, elbow, wrist |
| Incline push-up | Pecs, Front delts, Triceps | shoulder, elbow, wrist |
| Knee push-up | Pecs, Front delts, Triceps | shoulder, elbow, wrist |
| Low-to-high cable fly | Pecs, Front delts | shoulder |
| Lying cable fly | Pecs, Front delts | shoulder |
| Machine chest press | Pecs, Front delts, Triceps | shoulder, elbow, wrist |
| Pec deck | Pecs, Front delts | shoulder |
| Push-up | Pecs, Front delts, Triceps | shoulder, elbow, wrist |
| Seated cable fly | Pecs, Front delts | shoulder |
| Smith bench press | Pecs, Front delts, Triceps | shoulder, elbow, wrist |
| Smith decline press | Pecs, Front delts, Triceps | shoulder, elbow, wrist |
| Smith incline press | Pecs, Front delts, Triceps | shoulder, elbow, wrist |
| Weighted push-up | Pecs, Front delts, Triceps | shoulder, elbow, wrist |

## Back

| Exercise | Muscles listed | Joints loaded |
|---|---|---|
| Assisted chin-up | Lats, Biceps | shoulder, elbow |
| Assisted pull-up | Lats, Biceps | shoulder, elbow |
| Back extension | Lower back, Glutes, Hamstrings | lower back, hip |
| Band-assisted pull-up | Lats, Biceps | shoulder, elbow |
| Barbell shrug | Traps | neck, shoulder |
| Chest-supported row | Upper back, Lats | shoulder, elbow |
| Chest-supported T-bar row | Upper back, Lats | shoulder, elbow |
| Chin-up | Lats, Biceps | shoulder, elbow |
| Close-grip pulldown | Lats, Biceps | shoulder, elbow |
| DB pullover | Pecs, Lats | shoulder |
| DB shrug | Traps | neck, shoulder |
| Face pull | Rear delts, Upper back | shoulder, elbow |
| Inverted row | Upper back, Lats | shoulder, elbow |
| Lat pulldown | Lats, Biceps | shoulder, elbow |
| Machine pulldown | Lats, Biceps | shoulder, elbow |
| Machine pullover | Lats | shoulder |
| Machine row | Upper back, Lats | shoulder, elbow |
| Neutral-grip pull-up | Lats, Biceps | shoulder, elbow |
| One-arm cable row | Upper back, Lats | shoulder, elbow |
| One-arm DB row | Upper back, Lats | shoulder, elbow |
| One-arm pulldown | Lats | shoulder, elbow |
| Pull-up | Lats, Biceps | shoulder, elbow |
| Row | Lats, Upper back | shoulder, elbow, lower back |
| Seal row | Upper back, Lats | shoulder, elbow |
| Seated cable row | Upper back, Lats | shoulder, elbow |
| Straight-arm pulldown | Lats | shoulder |
| T-bar row | Upper back, Lats, Rear delts | shoulder, elbow, lower back |
| Trap-bar shrug | Traps | neck, shoulder |
| Underhand pulldown | Lats, Biceps | shoulder, elbow |
| Weighted back extension | Lower back, Glutes, Hamstrings | lower back, hip |
| Weighted chin-up | Lats, Biceps | shoulder, elbow |
| Weighted pull-up | Lats, Biceps | shoulder, elbow |
| Wide-grip cable row | Upper back, Rear delts, Lats | shoulder, elbow |

## Shoulders

| Exercise | Muscles listed | Joints loaded |
|---|---|---|
| Arnold press | Front delts, Side delts, Triceps | shoulder, elbow, wrist |
| Barbell front raise | Front delts | shoulder |
| Cable external rotation | Rotator cuff | shoulder |
| Cable front raise | Front delts | shoulder |
| Cable internal rotation | Rotator cuff | shoulder |
| Cable lateral raise | Side delts | shoulder |
| Cable rear delt row | Rear delts, Upper back | shoulder, elbow |
| Cable reverse fly | Rear delts, Upper back | shoulder |
| Chest-supported rear delt raise | Rear delts, Upper back | shoulder |
| DB shoulder press | Front delts, Side delts, Triceps | shoulder, elbow, wrist |
| Front raise | Front delts | shoulder |
| Kettlebell press | Front delts, Triceps | shoulder, elbow, wrist, lower back |
| Landmine press | Front delts, Triceps | shoulder, elbow, wrist, lower back |
| Lateral raise | Side delts | shoulder |
| Machine lateral raise | Side delts | shoulder |
| Machine reverse fly | Rear delts, Upper back | shoulder |
| Machine shoulder press | Front delts, Side delts, Triceps | shoulder, elbow, wrist |
| One-arm DB press | Front delts, Triceps | shoulder, elbow, wrist, lower back |
| Rear delt raise | Rear delts, Upper back | shoulder, lower back |
| Seated barbell press | Front delts, Side delts, Triceps | shoulder, elbow, wrist |
| Seated lateral raise | Side delts | shoulder |
| Seated rear delt raise | Rear delts, Upper back | shoulder |
| Side-lying external rotation | Rotator cuff | shoulder |
| Smith shoulder press | Front delts, Side delts, Triceps | shoulder, elbow, wrist |

## Arms

| Exercise | Muscles listed | Joints loaded |
|---|---|---|
| Cable curl | Biceps, Brachialis | elbow, wrist |
| Cable hammer curl | Forearms, Brachialis, Biceps | elbow, wrist |
| Cable overhead triceps extension | Triceps | shoulder, elbow, wrist |
| Close-grip push-up | Triceps, Pecs, Front delts | shoulder, elbow, wrist |
| Concentration curl | Brachialis, Biceps | elbow, wrist |
| Curl | Biceps | elbow, wrist |
| DB curl | Biceps, Brachialis | elbow, wrist |
| DB lying triceps extension | Triceps | elbow, wrist |
| DB overhead triceps extension | Triceps | shoulder, elbow, wrist |
| DB preacher curl | Brachialis, Biceps | elbow, wrist |
| Drag curl | Biceps, Brachialis | elbow, wrist |
| EZ-bar curl | Biceps, Brachialis | elbow, wrist |
| Hammer curl | Forearms, Brachialis, Biceps | elbow, wrist |
| Incline DB curl | Biceps, Brachialis | elbow, wrist |
| JM press | Triceps | shoulder, elbow, wrist |
| Machine curl | Brachialis, Biceps | elbow, wrist |
| Machine triceps extension | Triceps | elbow, wrist |
| One-arm cable curl | Biceps, Brachialis | elbow, wrist |
| One-arm pushdown | Triceps | elbow, wrist |
| Preacher curl | Brachialis, Biceps | elbow, wrist |
| Reverse curl | Forearms, Brachialis, Biceps, Grip | elbow, wrist |
| Reverse wrist curl | Forearms | wrist |
| Rope pushdown | Triceps | elbow, wrist |
| Seated DB curl | Biceps, Brachialis | elbow, wrist |
| Skull crusher | Triceps | elbow, wrist |
| Spider curl | Brachialis, Biceps | elbow, wrist |
| Triangle push-up | Triceps, Pecs, Front delts | shoulder, elbow, wrist |
| Triceps dip | Triceps, Pecs, Front delts | shoulder, elbow, wrist |
| Triceps kickback | Triceps | elbow, wrist |
| Triceps pushdown | Triceps | elbow, wrist |
| Wrist curl | Forearms, Grip | wrist |

## Quads

| Exercise | Muscles listed | Joints loaded |
|---|---|---|
| Barbell lunge | Quads, Glutes | lower back, hip, knee, ankle |
| Barbell reverse lunge | Quads, Glutes | lower back, hip, knee, ankle |
| Bodyweight squat | Quads, Glutes | hip, knee, ankle |
| Bulgarian split squat | Quads, Glutes | lower back, hip, knee, ankle |
| Curtsy lunge | Glutes, Quads | lower back, hip, knee, ankle |
| DB squat | Quads, Glutes | lower back, hip, knee, ankle |
| Goblet squat | Quads, Glutes | lower back, hip, knee, ankle |
| Hack squat | Quads, Glutes | lower back, hip, knee, ankle |
| Jump squat | Quads, Glutes, Calves | hip, knee, ankle |
| Kettlebell front squat | Quads, Glutes, Trunk | lower back, hip, knee, ankle |
| Lateral lunge | Quads, Glutes, Adductors | lower back, hip, knee, ankle |
| Lateral step-up | Quads, Glutes | lower back, hip, knee, ankle |
| Leg extension | Quads | knee |
| Leg press | Quads, Glutes | hip, knee, ankle |
| Lever squat | Quads, Glutes | lower back, hip, knee, ankle |
| Lunge | Quads, Glutes | lower back, hip, knee, ankle |
| Reverse lunge | Quads, Glutes | lower back, hip, knee, ankle |
| Single-leg box squat | Quads, Glutes | hip, knee, ankle |
| Single-leg leg extension | Quads | knee |
| Single-leg leg press | Quads, Glutes | hip, knee, ankle |
| Sled push | Quads, Glutes, Calves | hip, knee, ankle |
| Smith front squat | Quads, Glutes | wrist, lower back, hip, knee, ankle |
| Smith split squat | Quads, Glutes | lower back, hip, knee, ankle |
| Smith squat | Quads, Glutes | lower back, hip, knee, ankle |
| Split squat | Quads, Glutes | lower back, hip, knee, ankle |
| Step-up | Quads, Glutes | lower back, hip, knee, ankle |
| Walking lunge | Quads, Glutes | lower back, hip, knee, ankle |
| Zercher squat | Quads, Glutes, Upper back, Trunk | elbow, lower back, hip, knee, ankle |

## Hamstrings and glutes

| Exercise | Muscles listed | Joints loaded |
|---|---|---|
| Barbell glute bridge | Glutes, Hamstrings | hip |
| Cable hip abduction | Glutes | hip |
| Cable leg curl | Hamstrings | knee |
| Clamshell | Glutes | hip |
| DB hip thrust | Glutes, Hamstrings | hip |
| DB RDL | Hamstrings, Glutes, Lower back | lower back, hip |
| Glute bridge | Glutes, Hamstrings | hip |
| Glute-ham raise | Glutes, Hamstrings | hip, knee |
| Good morning | Hamstrings, Glutes, Lower back | lower back, hip |
| Hip thrust | Glutes, Hips, Upper back | hip |
| Kettlebell swing | Glutes, Hamstrings | lower back, hip |
| Lateral band walk | Glutes | hip |
| Lying leg curl | Hamstrings | knee |
| Machine hip abduction | Glutes | hip |
| Machine hip adduction | Adductors | hip |
| Machine hip thrust | Glutes, Hamstrings | hip |
| Nordic curl | Hamstrings | knee |
| Quadruped hip extension | Glutes | hip |
| RDL | Hamstrings, Lats, Glutes, Upper back | lower back, hip |
| Reverse hyper | Glutes, Hamstrings | lower back, hip |
| Seated leg curl | Hamstrings | knee |
| Side-lying hip abduction | Glutes | hip |
| Single-arm kettlebell swing | Glutes, Hamstrings | lower back, hip |
| Single-leg glute bridge | Glutes, Hamstrings | hip |
| Single-leg RDL | Glutes, Hamstrings | lower back, hip |
| Stability ball leg curl | Glutes, Hamstrings | hip, knee |
| Standing leg curl | Hamstrings | knee |
| Stiff-leg deadlift | Hamstrings, Glutes, Lower back | lower back, hip |

## Calves

| Exercise | Muscles listed | Joints loaded |
|---|---|---|
| Barbell calf raise | Calves | ankle |
| Donkey calf raise | Calves | ankle |
| Dumbbell calf raise | Calves | ankle |
| Leg press calf raise | Calves | ankle |
| Seated calf raise | Calves | ankle |
| Seated dumbbell calf raise | Calves | ankle |
| Single-leg calf raise | Calves | ankle |
| Smith calf raise | Calves | ankle |
| Standing calf raise | Calves | ankle |

## Core

| Exercise | Muscles listed | Joints loaded |
|---|---|---|
| Ab wheel rollout | Abs | shoulder, lower back |
| Bicycle crunch | Obliques, Abs | lower back |
| Bird dog | Abs, Lower back | lower back |
| Cable crunch | Abs | lower back |
| Cable woodchop | Obliques, Abs | shoulder, lower back |
| Dead bug | Abs | lower back |
| Farmer's walk | Grip, Abs | shoulder, wrist, lower back |
| Floor crunch | Abs | lower back |
| Front plank | Abs, Obliques | shoulder, lower back |
| Machine crunch | Abs, Obliques | lower back |
| Pallof press | Obliques, Abs | shoulder, lower back |
| Plate pinch carry | Grip | shoulder, wrist |
| Reverse crunch | Abs, Obliques | lower back |
| Side plank | Obliques, Abs | shoulder, lower back |
| Stability ball rollout | Abs | shoulder, lower back |
| Suitcase carry | Obliques, Grip, Abs | shoulder, wrist, lower back |
| Waiter's carry | Obliques, Abs | shoulder, lower back |
