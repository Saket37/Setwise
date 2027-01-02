package dev.saketanand.setwise.domain.model

import java.util.Locale

/**
 * Exercise names as words, for matching what someone types against the library: lower case,
 * no punctuation, gym shorthand spelled out ("db" → dumbbell, "ohp" → overhead press), a few
 * synonyms folded together ("flat" → bench).
 */
object ExerciseNames {

    fun words(name: String): List<String> =
        name.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()
            .split(" ")
            .filter { it.isNotEmpty() }
            .flatMap { word -> SHORTHAND[word]?.split(" ") ?: listOf(word) }
            .map { SYNONYMS[it] ?: it }
            .filter { it !in FILLER }

    /** Same words in any order: "Bench Press (Dumbbell)" and "dumbbell bench press". */
    fun sameName(a: String, b: String): Boolean = words(a).sorted() == words(b).sorted()

    /**
     * Library exercises that look like [typed], best first, with a 0–1 score (shared words over
     * all words). Exercises sharing no word are left out.
     */
    fun candidates(typed: String, library: List<Exercise>, max: Int = 5): List<Pair<Exercise, Double>> {
        val typedWords = words(typed).toSet()
        if (typedWords.isEmpty()) return emptyList()
        return library
            .map { exercise ->
                val words = words(exercise.name).toSet()
                val shared = (typedWords intersect words).size
                exercise to if (shared == 0) 0.0 else shared.toDouble() / (typedWords union words).size
            }
            .filter { (_, score) -> score > 0 }
            .sortedByDescending { (_, score) -> score }
            .take(max)
    }

    /**
     * The one exercise with the same name apart from equipment, whose equipment (if any) fits
     * what's typed: "deadlift" → Deadlift (Barbell), "Preacher Curl (Barbell)" → Preacher Curl,
     * "Bicep Curl (Barbell)" → Barbell Curl (not Cable Curl). Null if none, or several and none
     * with exactly the typed equipment ("bench press": barbell or dumbbell?).
     */
    fun onlyOneBesidesEquipment(typed: String, library: List<Exercise>): Exercise? {
        val typedWords = words(typed)
        val core = typedWords.filter { it !in EQUIPMENT_WORDS }.sorted()
        val gear = typedWords.filter { it in EQUIPMENT_WORDS }.toSet()
        if (core.isEmpty()) return null
        val same = library.filter { exercise ->
            val words = words(exercise.name)
            val nameGear = words.filter { it in EQUIPMENT_WORDS }.toSet()
            // Its equipment is (part of) what's typed: "(Bar)" for "Cable - Straight Bar".
            words.filter { it !in EQUIPMENT_WORDS }.sorted() == core && (gear.isEmpty() || gear.containsAll(nameGear)) && exercise.isDoneWith(gear)
        }
        if (same.size <= 1) return same.singleOrNull()
        return same.singleOrNull { exercise -> words(exercise.name).filter { it in EQUIPMENT_WORDS }.toSet() == gear }
    }

    /**
     * A name that doesn't say its variant means the usual one: "Lat Pulldown (Cable)" → Lat
     * Pulldown (Wide Grip), "seated row" → Seated Cable Row (V-Bar). Unless the typed equipment
     * rules it out ("Preacher Curl (Dumbbell)" isn't the barbell one).
     */
    fun usualVariant(typed: String, library: List<Exercise>): Exercise? {
        val typedWords = words(typed)
        val core = typedWords.filter { it !in EQUIPMENT_WORDS }.sorted()
        val gear = typedWords.filter { it in EQUIPMENT_WORDS }.toSet()
        // All the words first, its equipment too ("cable curl", "Face Pull (Cable)"), then without
        // equipment ("Lat Pulldown (Cable)").
        val exact = USUAL_VARIANTS[typedWords.sorted()]
        val usual = exact ?: USUAL_VARIANTS[core] ?: return null
        library.firstOrNull { it.name == usual }?.let { exercise -> return exercise.takeIf { exact != null || it.isDoneWith(gear) } }
        // Not among these (someone's own exercises): the one they do with other equipment. Not for a
        // pec deck, which is a machine already.
        if (gear.isNotEmpty() || "deck" in typedWords) return null
        return library.singleOrNull { withoutEquipment(it.name) == withoutEquipment(usual) }
    }

    /**
     * Nothing typed is left out: every word that isn't equipment is in [exercise]'s name ("preacher"),
     * and it isn't done with something else ("Standing Calf Raise (Barbell)" isn't the one on a machine).
     */
    fun coversAll(typed: String, exercise: Exercise): Boolean {
        val nameWords = words(exercise.name).toSet()
        val (gear, core) = words(typed).partition { it in EQUIPMENT_WORDS }
        return nameWords.containsAll(core) && exercise.isDoneWith(gear)
    }

    /**
     * The one exercise whose name has every typed word ("barbell row" → Bent-over Row
     * (Barbell)); null if none or several do ("bench": both bench presses).
     */
    fun onlyOneCovering(typed: String, library: List<Exercise>): Exercise? {
        val typedWords = words(typed).toSet()
        if (typedWords.isEmpty()) return null
        return library.singleOrNull { words(it.name).containsAll(typedWords) }
    }

    /**
     * [typed] with each word that's in no exercise name swapped for the one word that is and is a
     * letter away (two for words over 5 letters): what speech-to-text writes for gym words
     * ("squad" → squat, "flank" → plank, "full ops" → pull ups). Words with no single close
     * match stay as they are.
     */
    fun soundAlikeFixed(typed: String, library: List<Exercise>): String {
        val vocabulary = buildSet {
            library.forEach { addAll(rawWords(it.name)) }
            addAll(SHORTHAND.keys)
            SHORTHAND.values.forEach { addAll(it.split(" ")) }
            addAll(SYNONYMS.keys - "one")
            addAll(SYNONYMS.values)
        }
        // Right as they are, though no library name has them ("band" isn't "and"). Nothing is changed
        // to them either: "bend over" is bent, and "rucking" isn't running. A "rower" isn't a power clean.
        // And "ove" is over or "ope" rope, not one.
        val known = vocabulary + EQUIPMENT_WORDS + USUAL_VARIANTS.keys.flatten() + "one"
        return rawWords(typed).joinToString(" ") { word ->
            if (word in known || word.length < 3 || word.any { it.isDigit() }) return@joinToString word
            val allowed = if (word.length > 5) 2 else 1
            val closest = vocabulary.map { it to editDistance(word, it) }.filter { (_, d) -> d <= allowed }
            val best = closest.minOfOrNull { it.second } ?: return@joinToString word
            val tied = closest.filter { it.second == best }.map { it.first }
            // A word and its plural are one ("thruts": thrust or thrusts). Another tie goes to the word it
            // starts with: the same word with an ending ("pulled" → pull).
            tied.distinctBy { words(it) }.singleOrNull() ?: tied.singleOrNull { word.startsWith(it) } ?: word
        }
    }

    /** Edits (insert, delete, change, swap two neighbours) from [a] to [b]. */
    private fun editDistance(a: String, b: String): Int {
        val d = Array(a.length + 1) { i -> IntArray(b.length + 1) { j -> if (i == 0) j else if (j == 0) i else 0 } }
        for (i in 1..a.length) {
            for (j in 1..b.length) {
                val change = if (a[i - 1] == b[j - 1]) 0 else 1
                d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + change)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
            }
        }
        return d[a.length][b.length]
    }

    /** Without the model, a candidate this close is offered as "Already in your library?". */
    const val CLOSE_MATCH = 0.6

    private val SHORTHAND = mapOf(
        "db" to "dumbbell", "dbs" to "dumbbell", "dumbbells" to "dumbbell",
        "bb" to "barbell", "kb" to "kettlebell", "kbs" to "kettlebell",
        "ohp" to "overhead press", "rdl" to "romanian deadlift", "sldl" to "stiff leg deadlift",
        "dl" to "deadlift", "bp" to "bench press", "ez" to "ez bar",
        "pushup" to "push up", "pullup" to "pull up", "chinup" to "chin up", "situp" to "sit up",
        "pushups" to "push up", "pullups" to "pull up", "chinups" to "chin up", "situps" to "sit up",
        "skullcrusher" to "skull crusher", "skullcrushers" to "skull crusher",
        "pulldown" to "pull down", "pushdown" to "push down",
        "pulldowns" to "pull down", "pushdowns" to "push down",
    )

    private val SYNONYMS = mapOf(
        "flat" to "bench",
        "military" to "overhead",
        "presses" to "press", "curls" to "curl", "raises" to "raise", "rows" to "row",
        "squats" to "squat", "lunges" to "lunge", "flyes" to "fly", "flys" to "fly",
        "extensions" to "extension", "deadlifts" to "deadlift", "ups" to "up",
        "dips" to "dip", "kickbacks" to "kickback", "crunches" to "crunch", "shrugs" to "shrug", "thrusts" to "thrust",
        "thrusters" to "thruster",
        "one" to "single",
    )

    /** What gym shorthand, or another word for the same thing, stands for: "ohp" → overhead, press; "military" → overhead. */
    val MEANINGS: Map<String, List<String>> = SYNONYMS.mapValues { (_, word) -> listOf(word) } + SHORTHAND.mapValues { (_, words) -> words.split(" ") }

    /** The library's usual variant of a name said without one (the names it had before it named variants). */
    private val USUAL_VARIANTS: Map<List<String>, String> by lazy { usualVariants() }

    private fun usualVariants(): Map<List<String>, String> = listOf(
        "Lat Pulldown" to "Lat Pulldown (Wide Grip)",
        "Seated Row" to "Seated Cable Row (V-Bar)",
        "Seated Cable Row" to "Seated Cable Row (V-Bar)",
        "Cable Row" to "Seated Cable Row (V-Bar)",
        "Straight-arm Pulldown" to "Straight-arm Pulldown (Bar)",
        "Triceps Pushdown" to "Triceps Pushdown (Cable - Straight Bar)",
        "Overhead Triceps Extension" to "Overhead Triceps Extension (Dumbbell)",
        "Triceps Kickback" to "Triceps Kickback (Dumbbell)",
        "Skull Crusher" to "Skull Crusher (EZ Bar)",
        "Bicep Curl" to "Bicep Curl (Barbell)",
        "Preacher Curl" to "Preacher Curl (Barbell)",
        "Hammer Curl" to "Hammer Curl (Dumbbell)",
        "Concentration Curl" to "Concentration Curl (Dumbbell)",
        "Incline Curl" to "Incline Curl (Dumbbell)",
        "Face Pull" to "Face Pull (Rope)",
        "Upright Row" to "Upright Row (Barbell)",
        "Arnold Press" to "Arnold Press (Dumbbell)",
        "Lateral Raise" to "Lateral Raise (Dumbbell)",
        "Front Raise" to "Front Raise (Dumbbell)",
        "Rear Delt Fly" to "Rear Delt Fly (Dumbbell)",
        "Chest Fly" to "Chest Fly (Dumbbell)",
        "Incline Chest Fly" to "Incline Chest Fly (Dumbbell)",
        "Single-arm Row" to "Single-arm Row (Dumbbell)",
        "Wrist Curl" to "Wrist Curl (Dumbbell)",
        "Goblet Squat" to "Goblet Squat (Dumbbell)",
        "Bulgarian Split Squat" to "Bulgarian Split Squat (Dumbbell)",
        "Reverse Lunge" to "Reverse Lunge (Dumbbell)",
        "Walking Lunge" to "Walking Lunge (Dumbbell)",
        "Step-up" to "Step-up (Dumbbell)",
        "Stiff-leg Deadlift" to "Stiff-leg Deadlift (Barbell)",
        "Good Morning" to "Good Morning (Barbell)",
        "Sumo Deadlift" to "Sumo Deadlift (Barbell)",
        "Seated Calf Raise" to "Seated Calf Raise (Machine)",
        "Glute Kickback" to "Glute Kickback (Cable)",
        // Names the library had before, other words for the same exercise.
        "Cable Curl" to "Bicep Curl (Cable - Straight Bar)",
        "Cable Curl (Bar)" to "Bicep Curl (Cable - Straight Bar)",
        "Cable Crossover" to "Chest Fly (Cable)",
        "Pec Deck" to "Chest Fly (Machine)",
        "Reverse Pec Deck" to "Rear Delt Fly (Machine)",
        "One-arm Dumbbell Row" to "Single-arm Row (Dumbbell)",
        "Seated Dumbbell Shoulder Press" to "Overhead Press (Dumbbell)",
        "Dumbbell Shoulder Press" to "Overhead Press (Dumbbell)",
        // Strong's names for what's called something else here.
        "Running (Treadmill)" to "Treadmill",
        "Running" to "Outdoor Run",
        "Walking" to "Outdoor Walk",
        "Cycling (Indoor)" to "Stationary Bike",
        "Stair Machine" to "Stair Climber",
        "Face Pull (Cable)" to "Face Pull (Rope)",
        "Reverse Fly (Dumbbell)" to "Rear Delt Fly (Dumbbell)",
        "Reverse Fly (Cable)" to "Rear Delt Fly (Cable)",
        "Reverse Fly (Machine)" to "Rear Delt Fly (Machine)",
        "Bent Over One Arm Row (Dumbbell)" to "Single-arm Row (Dumbbell)",
        "Seated Overhead Press (Dumbbell)" to "Overhead Press (Dumbbell)",
        "Strict Military Press (Barbell)" to "Overhead Press (Barbell)",
        "Seated Calf Raise (Plate Loaded)" to "Seated Calf Raise (Machine)",
    ).plus(SHORT_NAMES).associate { (said, usual) -> words(said).sorted() to usual }

    /** Words that don't tell exercises apart ("Bicep Curl" is a curl). */
    private val FILLER = setOf("the", "a", "with", "on", "and", "bicep", "biceps")
}

private fun rawWords(text: String) =
    text.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), " ").trim().split(" ").filter { it.isNotEmpty() }

/**
 * [typed] is said like an exercise's name: one of its [nameWords] is in the library's names
 * ("pendlay"), or it's short for a whole name, also misheard ("squad"). Words that are only
 * part of one ("pr" is in Press) or close to one ("full", pull) aren't.
 */
fun namesAnExercise(typed: String, nameWords: List<String>, library: List<Exercise>): Boolean {
    val known = library.flatMapTo(mutableSetOf()) { rawWords(it.name) + ExerciseNames.words(it.name) }
    if (nameWords.any { it in known || it.removeSuffix("s") in known || ExerciseNames.words(it).any { word -> word in known } }) return true
    return isWholeName(typed, library) || isWholeName(ExerciseNames.soundAlikeFixed(typed, library), library)
}

private fun isWholeName(typed: String, library: List<Exercise>) = library.any { ExerciseNames.sameName(it.name, typed) } ||
    ExerciseNames.usualVariant(typed, library) != null || ExerciseNames.onlyOneBesidesEquipment(typed, library) != null

/** What people call an exercise for short, where the word alone would fit several ("bench" is in Bench Dip). */
private val SHORT_NAMES = listOf(
    "Bench" to "Bench Press (Barbell)",
    "Flat Bench" to "Bench Press (Barbell)",
    "Bench Press" to "Bench Press (Barbell)",
    "Dumbbell Press" to "Bench Press (Dumbbell)",
    "Incline Press" to "Incline Bench Press (Barbell)",
    "Squat" to "Back Squat (Barbell)",
    "Deadlift" to "Deadlift (Barbell)",
    "Split Squat" to "Bulgarian Split Squat (Dumbbell)",
    "Lunge" to "Walking Lunge (Dumbbell)",
    "Hamstring Curl" to "Lying Leg Curl",
    "Calf Raise" to "Standing Calf Raise (Machine)",
    "Standing Calf Raise" to "Standing Calf Raise (Machine)",
    "Row" to "Bent-over Row (Barbell)",
    "Dumbbell Row" to "Single-arm Row (Dumbbell)",
    "One-arm Row" to "Single-arm Row (Dumbbell)",
    "Pulldown" to "Lat Pulldown (Wide Grip)",
    "Rope Pulldown" to "Straight-arm Pulldown (Rope)",
    "Cable Rope Pulldown" to "Straight-arm Pulldown (Rope)",
    "Hyperextension" to "Back Extension",
    "Hyperextensions" to "Back Extension",
    "Dip" to "Chest Dip",
    "Shrug" to "Shrug (Barbell)",
    "Thrust" to "Hip Thrust (Barbell)",
    "Fly" to "Chest Fly (Dumbbell)",
    "Side Raise" to "Lateral Raise (Dumbbell)",
    "Pushdown" to "Triceps Pushdown (Cable - Straight Bar)",
    "Overhead Extension" to "Overhead Triceps Extension (Dumbbell)",
    "Kickback" to "Triceps Kickback (Dumbbell)",
    "Farmer's Walk" to "Farmer's Carry",
    "Farmers" to "Farmer's Carry",
    "Farmers Walk" to "Farmer's Carry",
    "Farmers Carry" to "Farmer's Carry",
    "Bike" to "Stationary Bike",
    "Air Bike" to "Assault Bike",
    "Rower" to "Rowing Machine",
    "Stairmaster" to "Stair Climber",
    "Stair Master" to "Stair Climber",
    "Jogging" to "Outdoor Run",
)

/** Attachments and the like (Strong: "Triceps Pushdown (Cable - Straight Bar)", "Leg Press (Plate Loaded)"). */
private val ATTACHMENT_WORDS = setOf("bar", "straight", "rope", "handle", "attachment", "plate", "loaded")

private val EQUIPMENT_WORDS = setOf("barbell", "dumbbell", "machine", "cable", "kettlebell", "smith", "ez", "bodyweight", "band") + ATTACHMENT_WORDS

private fun withoutEquipment(name: String) = ExerciseNames.words(name).filter { it !in EQUIPMENT_WORDS }.sorted()

/**
 * [typed] is this exercise without saying which variant: "lat pulldown" for Lat Pulldown (Close
 * Grip), "chest fly" for Chest Fly (Dumbbell). Not if it's done with something else, or another
 * attachment is named: "straight bar pushdown" isn't the V-bar one.
 */
fun Exercise.isVariantOf(typed: String): Boolean {
    val gear = ExerciseNames.words(typed).filter { it in EQUIPMENT_WORDS }
    val own = ExerciseNames.words(name)
    val fitsAttachment = own.none { it in ATTACHMENT_WORDS } || own.containsAll(gear.filter { it in ATTACHMENT_WORDS })
    return withoutEquipment(name.substringBefore(" (")) == withoutEquipment(typed) && isDoneWith(gear) && fitsAttachment
}

/** The brackets say more than what it's done with: "(Single Leg)", not "(Barbell)". */
val Exercise.isSpecialForm: Boolean get() = withoutEquipment(name.substringAfter(" (", "")).isNotEmpty()

/** One word, or only equipment, could mean any exercise that has it ("curl", "barbell row"). */
fun isOneWord(typed: String): Boolean = withoutEquipment(typed).size <= 1

/**
 * What's typed it's done with is in its name or is its equipment: "(Machine)" isn't the bodyweight
 * Crunch, "(Cable - Bar)" isn't the barbell one, and "smith machine" isn't any machine, or a barbell
 * without one. A "cable rope pushdown" isn't the one with a bar. The name
 * goes before the equipment: Preacher Curl (Barbell)'s is an EZ bar, but that one has its own name.
 * An attachment alone fits anything whose name doesn't say what it's done with, and a "bar" may be
 * a barbell.
 */
private fun Exercise.isDoneWith(gear: Collection<String>): Boolean {
    val nameWords = ExerciseNames.words(name)
    val nameSaysIt = nameWords.any { it in EQUIPMENT_WORDS && it !in ATTACHMENT_WORDS }
    val own = if (nameSaysIt) nameWords else nameWords + ExerciseNames.words(equipment)
    val (attachments, named) = gear.partition { it in ATTACHMENT_WORDS }
    val kinds = named.filter { it != "machine" }.ifEmpty { named }
    return when {
        "smith" in kinds && "smith" !in own -> false
        "rope" in attachments && "rope" !in own && nameWords.any { it in ATTACHMENT_WORDS } -> false
        kinds.isNotEmpty() -> kinds.any { it in own }
        attachments.isEmpty() || nameWords.none { it in EQUIPMENT_WORDS } -> true
        else -> attachments.any { it in own || (it == "bar" && "barbell" in own) }
    }
}
