package dev.saketanand.setwise.domain.model

import java.util.Locale

/**
 * What [QuickLogParser] read from a quick-log line: the words naming the exercise, the sets (or
 * a cardio entry, or "same as last time"), and the words it couldn't place. [isComplete]: every
 * word is accounted for, so the result can be trusted without asking the on-device model.
 */
data class QuickLogParse(
    val exercisePhrase: String?,
    val sets: List<SetFact> = emptyList(),
    val cardio: CardioValues? = null,
    val sameAsLastTime: Boolean = false,
    val leftover: List<String> = emptyList(),
    /** Whole numbers on their own, read as nothing ("pull ups 10, 8, 6"). */
    val bare: List<Int> = emptyList(),
    /** What sets don't say, in the line's order: [leftover], and "10 min" or "5 km". */
    val notInSets: List<String> = leftover,
    /** What a cardio entry doesn't say: [leftover], sets, and [replaced] values. */
    val notInCardio: List<String> = leftover,
    /** Cardio values given again later: the "5 min" of "5 min warm up, 20 min". */
    val replaced: List<String> = emptyList(),
) {
    val hasNumbers: Boolean get() = hasSomething || bare.isNotEmpty()
    val hasSomething: Boolean get() = sets.isNotEmpty() || cardio != null || sameAsLastTime
    val isComplete: Boolean get() = hasSomething && leftover.isEmpty()

    /** "30 min", and nothing that could be sets. */
    val isCardioOnly: Boolean get() = cardio != null && sets.isEmpty() && bare.isEmpty() && !sameAsLastTime
}

/**
 * The quick-log bar's own reader for the usual ways of writing sets: "3x8 at 60", "60x8x3",
 * "3 sets of 6 at 40", "100 for 5, 105 for 3", "30 for 10 twice", "8 reps at 20", "x12 x12 x10",
 * "3x45s", "3x12 at 50, last one 45 for 8", "same as last time", and cardio ("30 min 6% incline", "5 km", "level 8", "7 km/h"), also as
 * speech-to-text writes them ("three sets of eight at sixty", "3 by 8", "37 and a half"). Anything
 * else is left over, for the on-device model. Plain functions, unit-tested.
 */
object QuickLogParser {

    /** "5 5 4" or "x 5 x 5 x 4" → [5, 5, 4]; null if any isn't a believable rep count. */
    private fun repsList(text: String): List<Int>? =
        text.split(' ', '|').filter { it.toIntOrNull() != null }.map { it.toInt() }.takeIf { reps -> reps.all { it in 1..MAX_REPS } }

    // One ordered pass of patterns (the order decides which reading wins); splitting it would scatter that order.
    @Suppress("LongMethod", "CyclomaticComplexMethod")
    fun parse(text: String): QuickLogParse {
        val line = normalize(text)
        var rest = " $line "
        val found = mutableListOf<Read<List<SetFact>>>()
        val cardioRead = mutableListOf<Read<Regex>>()
        var cardio = CardioValues(durationSec = null)
        var sameAt: Int? = null
        var lastSetAt: Int? = null // "last one": what follows changes the final set

        fun take(regex: Regex, handle: (MatchResult) -> Boolean) {
            regex.findAll(rest).toList().forEach { match ->
                if (handle(match)) rest = rest.replaceRange(match.range, " ".repeat(match.value.length))
            }
        }
        fun sets(match: MatchResult, count: Int, weight: Double?, reps: Int?, seconds: Int?): Boolean {
            if (count !in 1..MAX_SETS) return false
            if (weight != null && weight !in 0.0..MAX_KG) return false
            if (reps != null && reps !in 1..MAX_REPS) return false
            if (seconds != null && seconds !in 1..MAX_SECONDS) return false
            found += Read(match.range.first, match.value, List(count) { SetFact(weight, reps, seconds) })
            return true
        }
        fun cardio(regex: Regex, read: (MatchResult) -> CardioValues) = take(regex) {
            cardioRead += Read(it.range.first, it.value, regex)
            cardio = read(it)
            true
        }
        fun num(match: MatchResult, group: Int) = match.groups[group]?.value?.toDouble()
        fun int(match: MatchResult, group: Int) = match.groups[group]?.value?.toIntOrNull()

        // "3 sets of bench at 15 reps": the count comes before the exercise, the set after it.
        var leadingCount: Int? = null
        take(LEADING_COUNT) { m -> m.range.first <= 1 && (int(m, 1) ?: 0) in 1..MAX_SETS && run { leadingCount = int(m, 1); true } }
        take(SAME) { sameAt = sameAt ?: it.range.first; true }
        take(LAST_SET) { lastSetAt = lastSetAt ?: it.range.first; true }
        // Cardio first: "km/h" before "km", "min" before plain numbers.
        cardio(SPEED) { cardio.copy(speedMinKmh = num(it, 1), speedMaxKmh = num(it, 1)) }
        cardio(DISTANCE) { cardio.copy(distanceKm = num(it, 1)) }
        cardio(MINUTES) { cardio.copy(durationSec = ((num(it, 1) ?: 0.0) * SECONDS_PER_MINUTE).toInt() + (int(it, 2) ?: 0)) }
        cardio(INCLINE) { cardio.copy(inclinePct = num(it, 1)) }
        cardio(LEVEL) { cardio.copy(level = int(it, 1)) }
        // Sets: the forms with the most numbers first.
        take(SETS_X_REPS_X_KG) { sets(it, int(it, 1) ?: 0, num(it, 3), int(it, 2), null) }
        take(SETS_X_KG_X_REPS) { sets(it, int(it, 1) ?: 0, num(it, 2), int(it, 3), null) }
        take(REPS_X_KG) { sets(it, 1, num(it, 2), int(it, 1), null) }
        // "60kg 3x8, 80kg 3x5" or "3x8 60kg, 3x5 80kg": how the line starts says which sets a weight goes with.
        val kgFirst = (KG.find(rest)?.range?.first ?: rest.length) < (COUNTED.find(rest)?.range?.first ?: rest.length)
        fun group(m: MatchResult, weight: Double?, at: Int): Boolean {
            val seconds = m.groups[at + 2]?.value == "s"
            return sets(m, int(m, at) ?: 0, weight, int(m, at + 1).takeUnless { seconds }, int(m, at + 1).takeIf { seconds })
        }
        val kgThenSets = { take(KG_THEN_SETS) { group(it, num(it, 1), at = 2) } }
        val setsThenWeight = { take(SETS_THEN_WEIGHT) { group(it, num(it, 4) ?: num(it, 5), at = 1) } }
        val kgThenReps = { take(KG_REPS) { sets(it, int(it, 3) ?: int(it, 4) ?: 1, num(it, 1), int(it, 2), null) } }
        val repsThenKg = { take(REPS_KG) { sets(it, 1, num(it, 2), int(it, 1), null) } }
        fun weightAndReps(m: MatchResult) = sets(m, 1, num(m, 1), int(m, 3), null)

        // "60x8" is weight × reps; "3x10" (small, whole, no kg) is sets × reps.
        fun isWeight(m: MatchResult) = m.groups[2] != null || (num(m, 1) ?: 0.0).let { it > MAX_SETS || it % 1.0 != 0.0 }

        /** Every form of sets with a weight, the ones with the most numbers first. */
        fun setsWithWeight() {
            (if (kgFirst) listOf(REPS_AT_WEIGHT_X_SETS) else listOf(REPS_AT_WEIGHT_X_SETS, REPS_KG_X_SETS)).forEach { form ->
                take(form) { sets(it, int(it, 3) ?: 0, num(it, 2), int(it, 1), null) }
            }
            (if (kgFirst) listOf(kgThenSets, setsThenWeight) else listOf(setsThenWeight, kgThenSets)).forEach { it() }
            take(WEIGHT_X_SETS_X_REPS) { sets(it, int(it, 2) ?: 0, num(it, 1), int(it, 3), null) }
            take(WEIGHT_FOR_SETS_OF) { group(it, num(it, 1), at = 2) }
            // "40 for 6 x 3" before the plain "a x b" forms read "6 x 3" as sets × reps. But "60 for 3x8" is 3 sets.
            take(WEIGHT_FOR_SETS_X_REPS) { m -> (m.groups[4] != null || (int(m, 2) ?: 0) < (int(m, 3) ?: 0)) && group(m, num(m, 1), at = 2) }
            take(WEIGHT_FOR_REPS) { m ->
                val count = int(m, 3) ?: int(m, 4) ?: int(m, 5) ?: if (m.groups[6] != null) 2 else 1
                sets(m, count, num(m, 1), int(m, 2), null)
            }
            take(REPS_AT_WEIGHT) { sets(it, 1, num(it, 2), int(it, 1), null) }
            if (!kgFirst) repsThenKg()
            // "100kg 5,5,5", "80 kg x 8, 8, 7", "22kg - 10, 9, 8": one weight, then each set's reps, commas or not.
            take(KG_THEN_REPS) { m -> repsList(m.groupValues[2])?.also { found += Read(m.range.first, m.value, it.map { r -> SetFact(num(m, 1), r, null) }) } != null }
            take(WEIGHT_X_REPS_X_SETS) { (it.groupValues[REP].isEmpty() || isWeight(it)) && sets(it, int(it, REP + 1) ?: 0, num(it, 1), int(it, 3), null) }
            take(SETS_X_REPS_X_WEIGHT) { sets(it, int(it, 1) ?: 0, num(it, 3), int(it, 2), null) } // the 60 of "3x8x60" is no count
            take(WEIGHT_X_REPS) { isWeight(it) && weightAndReps(it) }
            kgThenReps()
            repsThenKg()
            take(KG_REPS_ALONE) { sets(it, 1, num(it, 1), int(it, 2), null) }
        }
        // First what stands between two commas: in "2x10, 60kg 3x8" the 60 is the 3x8's. Only a list of reps goes on after a "|".
        rest = commas(text, line).fold(rest) { all, at -> all.replaceRange(at, at + 1, "|") }
        setsWithWeight()
        // Then a weight that's alone between them: "3x8, 60kg". But ", x8" is a next set's reps.
        rest = rest.replace(COMMA_NOT_BEFORE_X, " ")
        setsWithWeight()
        take(SETS_OF) { group(it, null, at = 1) }
        take(SETS_X_SECONDS) { sets(it, int(it, 1) ?: 0, null, null, int(it, 2)) }
        take(WEIGHT_X_REPS) { sets(it, int(it, 1) ?: 0, null, int(it, 3), null) }
        // Before "x3" is 3 reps.
        take(REPS_X_SETS) { sets(it, int(it, 2) ?: 0, null, int(it, 1), null) }
        take(SECONDS_X_SETS) { sets(it, int(it, 2) ?: 0, null, null, int(it, 1)) }
        take(X_REPS) { sets(it, 1, null, int(it, 1), null) }
        // "45 seconds, three times", "20 reps twice".
        take(SECONDS) { sets(it, int(it, 2) ?: if (it.groups[3] != null) 2 else 1, null, null, int(it, 1)) }
        take(REPS) { sets(it, int(it, 2) ?: if (it.groups[3] != null) 2 else 1, null, int(it, 1), null) }
        // "last one at 37.5": a weight alone only changes the final set.
        take(WEIGHT_ONLY) { m -> lastSetAt?.let { m.range.first > it } == true && sets(m, 1, num(m, 1) ?: num(m, 2), null, null) }

        rest = rest.replace('|', ' ')
        val words = WORDS.findAll(rest).map { Read(it.range.first, it.value, Unit) }
            .filter { it.text !in FILLER && it.text.any(Char::isLetterOrDigit) }.toList()
        // The exercise: the words before the first thing read (or all words if nothing was).
        val firstRead = (found.map { it.at } + cardioRead.map { it.at } + listOfNotNull(sameAt)).minOrNull()
        val (leading, after) = words.partition { firstRead == null || it.at < firstRead }
        val phrase = leading.filter { word -> word.text.any { it.isLetter() } }.joinToString(" ") { it.text }.ifEmpty { null }
        val numbersBefore = if (firstRead == null) emptyList() else leading.filter { word -> word.text.none { it.isLetter() } && word.text.any { it.isDigit() } }
        val ordered = found.sortedBy { it.at }
        val changed = lastSetAt?.let { at ->
            changeLastSet(ordered.filter { it.at < at }.flatMap { it.value }, ordered.filter { it.at > at }.flatMap { it.value })
        }
        val read = changed ?: ordered.flatMap { it.value }.filter { it.reps != null || it.seconds != null }
        val sets = leadingCount?.let { count -> read.singleOrNull()?.let { set -> List(count) { set } } } ?: read
        // A "last one" that couldn't be applied stays for the model.
        val last = if (lastSetAt != null && changed == null) listOf(Read(rest.length, "last", Unit)) else emptyList()
        val leftover = numbersBefore + after + last
        // Of each kind of value, the last one counts.
        val replaced = cardioRead.groupBy { it.value }.flatMap { (_, same) -> same.dropLast(1) }
        fun inOrder(parts: List<Read<*>>) = parts.sortedBy { it.at }.map { it.text }
        return QuickLogParse(
            exercisePhrase = phrase,
            bare = words.mapNotNull { word -> word.text.takeIf { w -> w.all { it.isDigit() } }?.toIntOrNull() },
            sets = sets,
            cardio = cardio.takeUnless { it.isEmpty },
            sameAsLastTime = sameAt != null,
            leftover = leftover.map { it.text },
            notInSets = inOrder(leftover + cardioRead),
            notInCardio = inOrder(leftover + found + replaced),
            replaced = inOrder(replaced),
        )
    }

    /** Something read from the line, or left over, and where: its parts are named in the line's order. */
    private class Read<T>(val at: Int, val text: String, val value: T)

    /** [line] with its minutes as a hold's seconds: "3x2 min" → "3x120 s", "1 min 30 sec" and "1:30" → "90 s". */
    fun minutesAsSeconds(line: String): String = line.lowercase(Locale.ROOT)
        .replace(DECIMAL_COMMA, "$1.$2")
        .replace(CLOCK) { "${it.groupValues[1].toInt() * SECONDS_PER_MINUTE + it.groupValues[2].toInt()} s" }
        .replace(MINUTES_SECONDS) { "${(it.groupValues[1].toDouble() * SECONDS_PER_MINUTE).toInt() + (it.groupValues[2].toIntOrNull() ?: 0)} s" }

    /**
     * Where [line] (from [withDigits]) may go on to another exercise: "bench 3x8 at 60," and
     * "treadmill 30 min". Only at words that aren't part of what's logged, with numbers before and
     * after them, and not at ones only about sets ("warm up", "each side": [ABOUT_SETS]). If they
     * name an exercise is for the caller to say.
     */
    fun splits(line: String): List<Pair<String, String>> {
        val whole = parse(line)
        val names = whole.leftover + whole.exercisePhrase.orEmpty().split(" ")
        return WORD.findAll(line).filter { it.value in names }
            .map { line.substring(0, it.range.first).trim() to line.substring(it.range.first) }
            .filter { (first, next) ->
                val named = parse(next).exercisePhrase.orEmpty()
                parse(first).hasNumbers && parse(next).hasNumbers && next.startsWith(named.substringBefore(" ")) && nameWords(named).isNotEmpty()
            }
            .toList()
    }

    /** The words of [phrase] that may name an exercise on their own: not only about the sets ("v bar", "two plates"). */
    fun nameWords(phrase: String): List<String> = phrase.split(" ").filter { it !in ABOUT_SETS && it.removeSuffix("s") !in ABOUT_SETS }

    /**
     * [before] with its final set changed by [change] ("3x12 at 50, last one only 9" → the third
     * is 50 × 9: what the change doesn't say stays). Null unless there are sets to change and
     * exactly one change.
     */
    private fun changeLastSet(before: List<SetFact>, change: List<SetFact>): List<SetFact>? {
        if (before.size < 2 || change.size != 1) return null
        val last = before.last()
        val new = change.single()
        return before.dropLast(1) + SetFact(new.weightKg ?: last.weightKg, new.reps ?: last.reps, new.seconds ?: last.seconds)
    }

    /**
     * [text] in lower case with spoken numbers as digits: "Thirty seven and a half" → "37.5",
     * "three sets of eight" → "3 sets of 8". Only number words next to a number or a word about
     * sets become digits: "one arm row" and "last one" keep theirs.
     */
    fun withDigits(text: String): String {
        val words = text.lowercase(Locale.ROOT)
            .replace(Regex("\\b(${TENS.keys.joinToString("|")})-"), "$1 ") // sixty-five
            .replace(Regex("\\b1[ -](?=(?:arm|leg|hand)\\b)"), "one ") // part of a name
            .trim()
            .split(Regex("\\s+"))
        val out = mutableListOf<String>()
        var i = 0
        while (i < words.size) {
            val number = if (words[i] == "one" && words.getOrNull(i + 1) in LIMBS) null else numberAt(words, i)
            if (number != null) {
                val (value, end) = number
                val neighbours = listOfNotNull(out.lastOrNull(), words.getOrNull(end))
                    .map { it.trimEnd(',', ';', '.') }
                val nearNumbers = neighbours.any { it in NUMBER_CONTEXT || it.firstOrNull()?.isDigit() == true }
                if (nearNumbers && out.lastOrNull() !in NOT_A_COUNT) {
                    out += value.toString() + words[end - 1].takeLastWhile { it in ",;." }
                    i = end
                    continue
                }
            }
            out += words[i]
            i++
        }
        return out.joinToString(" ")
            .replace(Regex("(\\d+) point (\\d+)"), "$1.$2")
            .replace(Regex("(\\d+) and a half\\b"), "$1.5")
    }

    /** The number spelled out from words[start] ("sixty five", "a hundred and ten") and where it ends. */
    private fun numberAt(words: List<String>, start: Int): Pair<Int, Int>? {
        // "a hundred" is 100, its "a" included: after "at a", it isn't next to a word about numbers.
        var i = if (words[start] == "a" && words.getOrNull(start + 1)?.startsWith("hundred") == true) start + 1 else start
        fun word() = words.getOrNull(i)?.trimEnd(',', ';', '.')
        fun belowHundred(): Int? {
            val tens = TENS[word()]
            if (tens != null) {
                i++
                if (!words[i - 1].last().isLetter()) return tens // "sixty, five"
                val unit = UNITS[word()]?.takeIf { it in 1..9 }?.also { i++ }
                return tens + (unit ?: 0)
            }
            return UNITS[word()]?.also { i++ }
        }
        var value = belowHundred()
        if (word() == "hundred" && (value == null || value in 1..9)) {
            i++
            value = (value ?: 1) * 100
            val afterHundred = i
            if (word() == "and") i++
            val rest = belowHundred()
            if (rest != null) value += rest else i = afterHundred
        }
        return value?.let { it to i }
    }

    /** The places in " [line] " (of [text], normalized) where [text] has a comma, or a dash between words. */
    private fun commas(text: String, line: String): List<Int> {
        val digits = withDigits(text).replace(DECIMAL_COMMA, "$1.$2")
        return BETWEEN_PARTS.findAll(digits).map { normalize(digits.substring(0, it.range.first)) }
            .filter { it.isNotEmpty() && " $line ".startsWith(" $it ") }.map { it.length + 1 }.toList()
    }

    private fun normalize(text: String): String {
        val digits = withDigits(text).replace('×', 'x').replace("@", " at ")
        val lastOne = LAST_ONE.find(digits)?.range?.first ?: digits.length
        // "+10kg", but "last one +5kg" is 5 more.
        var t = BEFORE_X.rewrite(digits.replace(PLUS) { if (it.range.first > lastOne) "+" else "" })
        // "3x8", "140x5x3" → "3 x 8", "140 x 5 x 3": again until nothing changes (a digit can end
        // one "x" and start the next, which one pass skips). Only an x written between digits:
        // in "x12 x12" each x belongs to the number after it.
        do {
            val before = t
            t = t.replace(DIGIT_X_DIGIT, "$1 x ")
        } while (t != before)
        return UNITS_AND_WORDS.rewrite(t).withCountsAtReps().replace(SPACES, " ").trim()
    }

    /** A pattern between spaces, without taking them: patterns can follow each other directly. */
    private fun r(pattern: String) = Regex("(?<=[ |])$pattern(?=[ |])")

    private const val N = "(\\d+(?:\\.\\d+)?)"
    private const val I = "(\\d+)"
    private val WORD = Regex("[^\\s,;:]+")
    private val WORDS = Regex("\\S+")
    private val DECIMAL_COMMA = Regex("(?<![\\d,])(\\d+),(\\d{1,2})(?![\\d,])")
    private val BETWEEN_PARTS = Regex("[,;:]|\\.(?!\\d)|(?<=\\s)[-–](?=\\s)")
    private val COMMA_NOT_BEFORE_X = Regex("\\|(?!xr \\d+[ |](?!sets? ))")
    private val PLUS = Regex("(?<!\\w)\\+(?=\\d)")
    private val LAST_ONE = Regex("\\b(?:last|final) (?:one|set)\\b")
    private val DIGIT_X_DIGIT = Regex("(\\d)x(?=\\d)")

    /** How a line is written, made the same: in this order, first what's done before "3x8" is taken apart. */
    private val BEFORE_X = listOf(
        Regex("(?<=\\d| )(kgs?|kilos?)(?:x| by )(?=\\d)") to "$1 x ",
        // 37,5 → 37.5; but "5,5,5" is a list of reps, not a decimal.
        DECIMAL_COMMA to "$1.$2",
        // After "3 sets", two spaces: withCountsAtReps needs to know.
        Regex("(?<=\\bsets?) ?(?:[,;:]|[-–](?= ))(?= ?\\d)") to "  ",
        BETWEEN_PARTS to " ",
        Regex("(\\d) (?:by|times) (?=\\d)") to "$1 x ", // "3 by 8", spoken
        // A lone "x12": 12 reps, not part of "a x b". Either the x is attached to its number
        // but not to the one before ("x12 x12 x10"), or it starts the reps with nothing
        // numeric before it ("dips x 12"). "60 x 8" and "3x8" are left as they are.
        Regex("(?<![a-z0-9.])x(?=\\d)") to "xr ",
        Regex("(?<![a-z0-9.])(?<![0-9.] )x (?=\\d)") to "xr ",
    )
    private val UNITS_AND_WORDS = listOf(
        Regex("(\\d)([a-z%/]+)") to "$1 $2", // "60kg", "45sec", "6%", "7km/h"
        Regex("\\b(kgs|kilos?|kilograms?)\\b") to "kg",
        Regex("\\b(kms|kilometers?|kilometres?)\\b") to "km",
        Regex("\\bpercent\\b") to "%",
        Regex("\\b(seconds?|secs?)\\b") to "s",
        Regex("\\b(minutes?|mins?)\\b") to "min",
        Regex("\\breps?\\b") to "rep",
        Regex("\\bkg xr (?=\\d)") to "kg x ", // the x of "60kg x 8" isn't a lone one
        LAST_ONE to "lastset",
    )
    private val CLOCK = Regex("(?<![\\d:])(\\d{1,2}):([0-5]\\d)(?![\\d:])(?: ?min(?:ute)?s?\\b)?")
    private val MINUTES_SECONDS = Regex("(?<![\\d.])$N ?min(?:ute)?s?\\b(?: (?:and )?(\\d{1,2}) ?s(?:ec|econd)?s?\\b)?")
    private val SAME = r("(?:same as last(?: time)?|repeat last(?: time)?|same again)")
    private val LAST_SET = r("lastset")
    private val SPEED = r("(?:speed (?:of |at )?)?$N ?(?:km/h|kmh|kph)")
    private val DISTANCE = r("(?:distance (?:of )?)?$N ?km")
    private val MINUTES = r("(?:time (?:of )?)?$N ?min(?: (?:and )?$I s)?")
    private val INCLINE = r("(?:incline (?:of |at )?)?$N ?%(?: incline)?")
    private val LEVEL = r("(?:level|lvl) $I")

    /** Sets × reps, or seconds: "3 x 8", "3 sets of 8 rep", "3 x 45 s". The "5 x 3" of "140 x 5 x 3" isn't. */
    private const val GROUP = "$I (?:x|(?:more )?sets? of) $I(?: (rep|s))?"
    private const val NEW_GROUP = "(?<!x )(?<!\\d for )(?<!kg for )$GROUP"

    /** After a weight in kg that isn't for the sets before it, but for reps of its own: "3x8 60kg 5 reps". */
    private const val NO_REPS = "(?! (?:x|for|\\d+ rep(?! [\\d.]+ kg)|\\d+[ |]\\d+)[ |])"

    /** "8 rep", not the end of "3 x 8 rep" or "3 sets of 8 rep". */
    private const val ONE_SET = "(?<!x )(?<!sets?[ |]of )$I rep"
    private val KG = r("$N kg")
    private val COUNTED = r("$I (?:x|rep|sets?)")
    private val KG_THEN_SETS = r("(?<!rep )(?<!rep at )(?<!rep with )(?:(?:at|with) )?$N kg (?:for (?=\\d+ (?:more )?sets? ))?$GROUP(?! (?:rep )?(?:kg|(?:at|with) [\\d.]+) )")
    private val SETS_THEN_WEIGHT = r("$NEW_GROUP(?: sets?)? (?:(?:(?:at|with) )?$N kg$NO_REPS|(?:at|with) $N)")
    private val SETS_X_REPS_X_KG = r("$I x $I x $N kg")
    private val SETS_X_KG_X_REPS = r("$I x $N kg x $I")
    private val REPS_X_KG = r("$I x $N kg(?! x )")
    private val SETS_OF = r(NEW_GROUP.replace("x|", ""))

    /** The group with the "rep" in [WEIGHT_X_REPS_X_SETS]; the sets are in the next one. */
    private const val REP = 4
    private val WEIGHT_X_SETS_X_REPS = r("(?<!x )$N(?: kg)? x $I x $I rep")
    private val WEIGHT_X_REPS_X_SETS = r("(?<!x )$N( kg)? x $I(?: x|( rep) xr?(?! \\d+[ |]xr )) $I(?: sets?)?(?! (?:kg|x|rep|s) )")
    private val SETS_X_REPS_X_WEIGHT = r("(?<!x )$I x $I x $N")
    private val SETS_X_SECONDS = r("$I x $I s")
    private val WEIGHT_X_REPS = r("$N( kg)? x $I(?: rep)?")
    private val WEIGHT_FOR_SETS_OF = r("(?:(?:at|with) )?$N(?: kg)? for ${GROUP.replace("x|", "")}")
    private val WEIGHT_FOR_SETS_X_REPS = r("$N(?: kg)? for $I x $I(?: (rep))?(?! sets? )")
    private val WEIGHT_FOR_REPS = r("$N(?: kg)? for $I(?:(?: x| rep xr?(?! \\d+[ |]xr )) $I(?: sets?)?|(?: rep)?(?: (?:for $I sets?|$I times|(twice)))?)")
    private val REPS_AT_WEIGHT = r("$ONE_SET (?:at|with) $N(?: kg)?")
    private val KG_REPS = r("$N kg $I rep(?: (?:(?:xr )?$I sets?(?![ |]of )|xr $I(?![ |]xr )))?")
    private val REPS_KG = r("$ONE_SET $N kg$NO_REPS")
    private val REPS_KG_X_SETS = r("$ONE_SET $N kg x $I(?: sets?)?(?![ |]xr )")
    private val REPS_AT_WEIGHT_X_SETS = r("$ONE_SET (?:at|with) $N(?: kg)? x $I(?: sets?)?(?![ |]xr )")
    private val KG_REPS_ALONE = r("$N kg(?: |\\|xr )$I(?=\\|| (?:$|[\\d.]+ kg ))")
    private val REPS_X_SETS = r("$I rep xr $I(?: sets?)?(?![ |](?:rep|kg|s|xr) )")
    private val LEADING_COUNT = r("$I sets?(?: of)?(?= [a-z])")
    private val KG_THEN_REPS = r(
        "$N kg((?: xr?)?(?:[ |]\\d{1,3}(?![ |](?:kg|x|s|sets?|rep (?:xr?|at|with|[\\d.]+ kg))[ |])){2,}" +
            "|(?: x|\\|xr) \\d{1,3}(?:[ |]xr \\d{1,3})+|(?: x \\d{1,3}){3,})"
    )
    private val SECONDS_X_SETS = r("$I s[ |]xr $I(?! s )") // also "45s, x3": after a hold it's a count
    private val X_REPS = r("(?:xr|kg x) $I") // the kg of "3x8 at 60kg x5" is the 3x8's
    private val SECONDS = r("$I s(?: (?:$I times|(twice)))?")
    private val REPS = r("$I rep(?: (?:$I times|(twice)))?")
    private val WEIGHT_ONLY = r("(?:(?:at|with) $N(?: kg)?|$N kg)(?! (?:kg )?(?:less|more|lighter|heavier) )")

    private val FILLER = setOf(
        "and", "then", "set", "sets", "rep", "kg", "x", "at", "for", "of", "with", "the", "a", "in", "did", "i", "my",
        "but", "only", "just", "was", "to",
    )

    /** Words about how sets were done. Some are in exercise names too, but don't name one alone: "up" isn't a pull-up. */
    private val ABOUT_SETS = setOf(
        "", "warm", "up", "down", "back", "off", "top", "slow", "high", "low", "good", "cheat", "cluster", "rpe", "assisted", "unassisted",
        "each", "per", "side", "sides", "arm", "arms", "leg", "legs", "hand", "left", "right", "one", "single", "both",
        "close", "wide", "grip", "narrow", "front", "reverse", "seated", "standing", "lying", "straight", "bodyweight", "loaded", "handle", "angled", "rom",
        "underhand", "knee", "bent", "over", "floor", "chest", "hip", "hanging", "inverted", "stiff", "supported", "upright", "rear", "power", "drag", "stationary",
        "bumped",
        "barbell", "dumbbell", "dumbbells", "db", "dbs", "bb", "kb", "kettlebell", "machine", "cable", "smith", "bar", "ez", "rope", "band", "plate",
    )

    private val UNITS = listOf(
        "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven",
        "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen",
    ).withIndex().associate { (value, word) -> word to value }
    private val TENS = listOf("twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")
        .withIndex().associate { (index, word) -> word to (index + 2) * 10 }

    /** Words around a number in a log line: a number word next to one is a number. */
    private val NUMBER_CONTEXT = setOf(
        "set", "sets", "of", "rep", "reps", "at", "for", "with", "x", "by", "times", "and", "point", "more",
        "kg", "kgs", "kilo", "kilos", "kilograms", "s", "sec", "secs", "second", "seconds", "min", "mins", "minute", "minutes",
        "km", "kms", "kilometers", "kilometres", "level", "percent", "%", "incline",
    )

    /** "one arm row": a word, not a count. */
    private val LIMBS = setOf("arm", "leg", "hand")

    /** "last one", "the one": a word, not a count. */
    private val NOT_A_COUNT = setOf("last", "the", "that", "this", "each", "every", "which")

    private const val MAX_SETS = 20
    private const val MAX_REPS = 100
    private const val MAX_SECONDS = 3_600
    private const val SECONDS_PER_MINUTE = 60
    private const val MAX_KG = 500.0
}

private fun List<Pair<Regex, String>>.rewrite(text: String) = fold(text) { all, (regex, with) -> all.replace(regex, with) }

/**
 * "3 sets 8 reps" → "3 sets of 8 reps". Not if the line lists as many ("3 sets: 12 reps, 10 reps, 8
 * reps"). After a comma or a colon only if it says a count, then its reps, each time: in "8 reps at
 * 60kg 3 sets, 5 reps at 80kg" the count is for what's before it.
 */
private fun String.withCountsAtReps(): String {
    val counts = COUNT.findAll(this).toList()
    val reps = REPS.findAll(this).toList()
    val isTotal = reps.size > 1 && counts.singleOrNull()?.groupValues?.get(1)?.toIntOrNull() == reps.size
    val inPairs = counts.size == reps.size && counts.zip(reps).all { (count, its) -> count.range.first < its.range.first }
    return if (isTotal) this else replace(if (inPairs) COUNT_THEN_REPS else COUNT_AT_REPS, "$1 of ")
}

private val SPACES = Regex("\\s+")
private val COUNT = Regex("\\b(\\d+) sets?\\b")
private val REPS = Regex("\\b\\d+ (?:rep|s)\\b")

/** Not the one in "60 for 8 for 3 sets, 5 reps" or "60kg 8 reps 3 sets, 5 reps". */
private const val COUNT_OF_ITS_OWN = "(?<!for \\d{1,3} for )(?<!rep )(?<!rep for )(\\b\\d+ sets?)"
private val COUNT_AT_REPS = Regex("$COUNT_OF_ITS_OWN (?=\\d+ (?:rep|s)\\b)")
private val COUNT_THEN_REPS = Regex("$COUNT_OF_ITS_OWN +(?=\\d+ (?:rep|s)\\b)")
