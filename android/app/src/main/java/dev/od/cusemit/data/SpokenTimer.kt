package dev.od.cusemit.data

import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Turns a transcript from an on-device speech model into a timer command, with
 * no network: the offline counterpart of the prompt sent to Gemini. Understands
 * Ukrainian, Polish and English.
 *
 * Words are compared in a folded form (see [fold]) because small models mix up
 * neighbouring spellings: "таймар" for "таймер", "tymer" for "timer". Anything
 * that could mean two things is refused rather than guessed.
 */
fun parseSpokenTimer(transcript: String, now: ZonedDateTime = ZonedDateTime.now()): VoiceTimerCommand {
    val heard = transcript.trim()
    if (heard.isEmpty()) throw Exception("No words were recognized. Please try speaking again after Listening appears.")
    return SpokenTimer(heard, now).parse()
}

private class Word(val text: String) {
    val key = fold(text)
    var used = false
}

/** Lower case, no accents or soft signs, and one letter for sounds that models confuse. */
internal fun fold(text: String): String = buildString {
    for (char in text.lowercase()) append(
        when (char) {
            'ą' -> "a"; 'ć' -> "c"; 'ę' -> "e"; 'ł' -> "l"; 'ń' -> "n"; 'ó' -> "o"; 'ś' -> "s"; 'ź', 'ż' -> "z"
            'і', 'ї', 'ы' -> "и"; 'э', 'є' -> "е"; 'ё' -> "о"; 'ў', 'ю' -> "у"; 'я' -> "а"; 'ґ' -> "г"
            'ь', 'ъ', '\'', '’', 'ʼ', '`', '‘' -> ""
            else -> char.toString()
        },
    )
}

private fun words(vararg text: String): Set<String> = text.flatMap { it.split(' ') }.map(::fold).toSet()

/** How many letters have to change to turn one word into the other, up to [limit]. */
private fun distance(a: String, b: String, limit: Int): Int {
    if (abs(a.length - b.length) > limit) return limit + 1
    var previous = IntArray(b.length + 1) { it }
    for (i in 1..a.length) {
        val row = IntArray(b.length + 1)
        row[0] = i
        for (j in 1..b.length) row[j] = min(
            min(row[j - 1], previous[j]) + 1,
            previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1,
        )
        previous = row
    }
    return previous[b.length]
}

private fun Word.isIn(set: Set<String>): Boolean = key in set
private fun Word.isLike(set: Set<String>): Boolean =
    key in set || key.length >= 5 && set.any { it.length >= 5 && distance(key, it, 1) <= 1 }

// ── Vocabulary ───────────────────────────────────────────────────────────────

private val CARDINALS: Map<String, Int> = buildMap {
    fun add(value: Int, text: String) = text.split(' ').forEach { put(fold(it), value) }
    add(0, "нуль zero")
    add(1, "один одна одну одне jeden jedna jedną jedno one")
    add(2, "два дві двох dwa dwie dwóch two")
    add(3, "три трьох trzy trzech three")
    add(4, "чотири чотирьох cztery czterech four")
    add(5, "п'ять п'яти pięć pięciu five")
    add(6, "шість шести sześć sześciu six")
    add(7, "сім семи siedem siedmiu seven")
    add(8, "вісім восьми osiem ośmiu eight")
    add(9, "дев'ять дев'яти dziewięć dziewięciu nine")
    add(10, "десять десяти dziesięć dziesięciu ten")
    add(11, "одинадцять одинадцяти jedenaście jedenastu eleven")
    add(12, "дванадцять дванадцяти dwanaście dwunastu twelve")
    add(13, "тринадцять тринадцяти trzynaście trzynastu thirteen")
    add(14, "чотирнадцять чотирнадцяти czternaście czternastu fourteen")
    add(15, "п'ятнадцять п'ятнадцяти piętnaście piętnastu fifteen")
    add(16, "шістнадцять шістнадцяти szesnaście szesnastu sixteen")
    add(17, "сімнадцять сімнадцяти siedemnaście siedemnastu seventeen")
    add(18, "вісімнадцять вісімнадцяти osiemnaście osiemnastu eighteen")
    add(19, "дев'ятнадцять дев'ятнадцяти dziewiętnaście dziewiętnastu nineteen")
    add(20, "двадцять двадцяти dwadzieścia dwudziestu twenty")
    add(30, "тридцять тридцяти trzydzieści trzydziestu thirty")
    add(40, "сорок сорока czterdzieści czterdziestu forty fourty")
    add(50, "п'ятдесят п'ятдесяти pięćdziesiąt pięćdziesięciu fifty")
    add(60, "шістдесят шістдесяти sześćdziesiąt sześćdziesięciu sixty")
    add(70, "сімдесят сімдесяти siedemdziesiąt siedemdziesięciu seventy")
    add(80, "вісімдесят вісімдесяти osiemdziesiąt osiemdziesięciu eighty")
    add(90, "дев'яносто dziewięćdziesiąt dziewięćdziesięciu ninety")
    add(100, "сто ста stu hundred")
}

/** Hours are said as ordinals in Ukrainian and Polish: "о сьомій", "o siódmej". */
private val ORDINALS: Map<String, Int> = buildMap {
    val endings = listOf("а", "у", "ий", "ои", "ои", "и", "ой", "a", "ej", "e")
    fun add(value: Int, text: String) = text.split(' ').forEach { stem -> endings.forEach { put(fold(stem) + it, value) } }
    add(1, "перш pierwsz"); add(2, "друг drug"); add(3, "трет trzeci"); add(4, "четверт czwart")
    add(5, "п'ят piąt"); add(6, "шост szóst"); add(7, "сьом сем siódm"); add(8, "восьм ósm")
    add(9, "дев'ят dziewiąt"); add(10, "десят dziesiąt"); add(11, "одинадцят jedenast"); add(12, "дванадцят dwunast")
    add(13, "тринадцят trzynast"); add(14, "чотирнадцят czternast"); add(15, "п'ятнадцят piętnast")
    add(16, "шістнадцят szesnast"); add(17, "сімнадцят siedemnast"); add(18, "вісімнадцят osiemnast")
    add(19, "дев'ятнадцят dziewiętnast"); add(20, "двадцят dwudziest")
    // "п'яти" and the like are cardinals in the genitive.
    CARDINALS.keys.forEach(::remove)
}

private val HOURS = words("година годину години годин годині час godzina godzinę godziny godzin godzinie hour hours")
private val MINUTES = words("хвилина хвилину хвилини хвилин хвилинку минут минуты минуту minuta minutę minuty minut minute minutes min хв")
private val SECONDS = words("секунда секунду секунди секунд sekunda sekundę sekundy sekund second seconds sec сек")

/** Forms that mean exactly one when no number comes before them. */
private val SINGLE = words("годину хвилину хвилинку секунду godzinę minutę sekundę hour minute second")

private val HALF_JOINED = mapOf(fold("півгодини") to 1800, fold("півгоди") to 1800, fold("півхвилини") to 30, fold("półgodziny") to 1800)
private val HALF = words("пів пол pół half")
private val ONE_AND_HALF = words("півтори півтора półtorej półtora")
private val QUARTER = words("чверть kwadrans quarter")
private val QUARTERS = words("чверті quarters kwadranse")
private val AND = words("і й та з i z and")
private val A = words("a an")

private val TIMER = words(
    "таймер таймера таймери таймерів таймеру timer timera timery timerów timers tajmer tajmera tajmery tymer taimer",
    "minutnik minutnika minutniki minutników будильник будильники нагадування alarm alarmy alarms times timor",
)
private val CANCEL = words(
    "скасуй скасувати скасую скасує скасуйте видали видалити відміни відмінити прибери прибрати зупини вимкни",
    "anuluj anulować nuluj nulu usuń usunąć skasuj skasować odwołaj wyłącz cancel delete remove stop clear",
)
private val LAST = words("останній останнього останню ostatni ostatniego ostatnią last latest recent")
private val ALL = words("всі усі все усе всіх усіх wszystkie wszystko all every")
private val NOT = words("не ні nie not don't dont never")

private val QUIET = words("беззвучно беззвучний тихо тихий cicho cichy bezgłośnie silent silently quiet quietly")
private val WITHOUT = words("без bez no without")
private val WITH = words("зі із з z ze with")
private val SOUND = words("звуку звук звуком dźwięku dźwięk dźwiękiem dzwonka sound")

private val TODAY = words("сьогодні dziś dzisiaj today")
private val TOMORROW = words("завтра jutro tomorrow")
private val AFTER_TOMORROW = words("післязавтра pojutrze")
private val MORNING = words("ранку вранці зранку rano ranem morning am")
private val AFTERNOON = words("дня вдень południu afternoon pm")
private val EVENING = words("вечора ввечері увечері вечером wieczorem wieczór evening tonight")
private val NIGHT = words("ночі вночі уночі nocy night")
private val NOON = words("опівдні południe noon midday")
private val MIDNIGHT = words("опівночі північ północ północy midnight")
private val PAST = words("po past after")
private val TO = words("do to till")
private val BEFORE = words("за za")
private val HALF_PAST = words("пів опів wpół")
/** Words that announce a clock time, so a bare number after them is an hour. */
private val AT = words("о об o at")
private val CLOCK = words("o'clock oclock")
private val DATES = words(
    "понеділок вівторок середу четвер п'ятницю суботу неділю понеділка вівторка середи четверга п'ятниці суботи неділі",
    "poniedziałek wtorek środę czwartek piątek sobotę niedzielę",
    "monday tuesday wednesday thursday friday saturday sunday",
    "січня лютого березня квітня травня червня липня серпня вересня жовтня листопада грудня",
    "stycznia lutego marca kwietnia maja czerwca lipca sierpnia września października listopada grudnia",
    "january february april june july august september october november december",
)

/** Dropped from both ends of what is left over; the rest is the timer's name. */
private val FILLER = TIMER + AND + A + AT + TO + BEFORE + WITH + CLOCK + words(
    "постав поставити поставь постави встанови установи запусти увімкни включи зроби створи додай заведи нагадай нагадати засічи мені",
    "ustaw ustawić nastaw włącz zrób stwórz dodaj uruchom odpal przypomnij mi",
    "set start make create add run put remind me give",
    "на для про через у в до що щоб будь ласка",
    "na dla w za o że żeby proszę",
    "for in on about please of the that time are or er until",
    "ставта ustav tyjmer tyjmemer ustawta ustawtaimer ustavtajmer ustavtaimer",
)

private class SpokenTimer(val heard: String, val now: ZonedDateTime) {
    private val words: List<Word> = TOKEN.findAll(
        heard.replace(MERIDIEM) { it.groupValues[1].lowercase() + "m" }
            .replace(Regex("\\bto morrow\\b", RegexOption.IGNORE_CASE), "tomorrow")
            .replace(Regex("\\bo'clock\\b", RegexOption.IGNORE_CASE), "oclock"),
    ).map { Word(it.value) }.toList()

    private class Number(val value: Double, val next: Int, val digits: String? = null)

    private fun word(index: Int): Word? = words.getOrNull(index)
    private fun at(index: Int, set: Set<String>): Boolean = word(index)?.isIn(set) == true
    private fun use(range: IntRange) = range.forEach { words[it].used = true }

    private fun unclear(): Nothing = throw Exception(
        "Heard “${heard.take(160)}”. Please say a timer duration, a specific time, cancel last timer, or cancel all timers.",
    )

    fun parse(): VoiceTimerCommand {
        // "Of an hour" has lost the "quarter" before it; an hour would be wrong.
        if (words.firstOrNull()?.key == "of") unclear()
        // "Двадцять п'хвилин" has swallowed the rest of "п'ять".
        if (words.any { it.key.startsWith(fold("п'хв")) }) unclear()
        cancellation()?.let { return it }
        if (words.any { it.isLike(NOT) && !it.used } && words.none { it.isIn(QUIET) || it.isIn(SOUND) }) unclear()
        val sound = sound()
        if (words.any { it.isIn(DATES) })
            throw Exception("Heard “${heard.take(160)}”. Offline recognition understands today and tomorrow, but not other dates.")
        // "Half to eight" before durations, or its "half" would be read as a length.
        val target = spokenHalfOrQuarter() ?: run {
            val seconds = duration()
            if (seconds != null) {
                if (time(probe = true) != null) unclear()
                if (words.any { !it.used && (it.isIn(TODAY) || it.isIn(TOMORROW) || it.isIn(AFTER_TOMORROW)) }) unclear()
                // "Двадцять п'лин 30 секунд": a number whose unit was misheard is missing from the length.
                if (words.indices.any { !words[it].used && (cardinal(it) != null || words[it].text[0].isDigit()) }) unclear()
                if (seconds !in 1..MAX_DURATION_SECONDS)
                    throw Exception("Choose a duration between 1 second and 99 hours, 59 minutes, 59 seconds.")
                return VoiceTimerCommand(heard.take(2000), label(), "duration", seconds, "", sound)
            }
            time() ?: unclear()
        }
        val moment = resolve(target)
        return VoiceTimerCommand(
            heard.take(2000), label(), "datetime", 0, moment.format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx")), sound,
        )
    }

    // ── Cancelling ───────────────────────────────────────────────────────────

    private fun cancellation(): VoiceTimerCommand? {
        val verb = words.indexOfFirst { it.isLike(CANCEL) }
        if (verb < 0) return null
        // "A nuluj" is how the small model writes "anuluj"; a later verb is part of a name.
        if (verb > 1) return null
        if (words.any { it.isIn(NOT) }) unclear()
        val last = words.any { it.isLike(LAST) || it.key.startsWith("last") }
        val all = words.any { it.isIn(ALL) }
        // A length or a name would single out one timer, which is not supported.
        if (last == all || words.any { it.key in CARDINALS || it.key[0].isDigit() }) unclear()
        return VoiceTimerCommand(heard.take(2000), "Timer", if (all) "cancel_all" else "cancel_last", 0, "", "default")
    }

    private fun sound(): String {
        for (i in words.indices) {
            val negated = i > 0 && words[i - 1].isIn(NOT)
            if (words[i].isLike(QUIET)) {
                use(i..i)
                if (negated) use(i - 1..i)
                return if (negated) "default" else "off"
            }
            if (i + 1 < words.size && words[i + 1].isLike(SOUND)) {
                val off = words[i].isIn(WITHOUT)
                if (!off && !words[i].isIn(WITH)) continue
                use(i..i + 1)
                if (negated) use(i - 1..i)
                return if (negated) "default" else if (off) "off" else "on"
            }
        }
        return "default"
    }

    // ── Numbers and durations ────────────────────────────────────────────────

    private fun cardinal(index: Int): Int? {
        val key = word(index)?.key ?: return null
        CARDINALS[key]?.let { return it }
        // Only long words: between short ones a single letter is a different number.
        if (key.length < 7 || key in ORDINALS) return null
        return CARDINALS.entries.filter { it.key.length >= 7 && distance(key, it.key, 1) <= 1 }.map { it.value }.distinct().singleOrNull()
    }

    private fun number(index: Int): Number? {
        val text = word(index)?.text ?: return null
        if (text[0].isDigit()) {
            val value = text.replace(',', '.').toDoubleOrNull() ?: return null
            return Number(value, index + 1, text)
        }
        var next = index
        var total = 0
        var room = 1000
        while (true) {
            val value = cardinal(next) ?: break
            val size = if (value >= 100) 100 else if (value >= 20) 10 else 1
            if (size >= room) {
                // "One hundred" in English.
                if (value == 100 && total in 1..9) total *= 100 else break
            } else total += value
            room = if (value in 10..19 || value == 0) 1 else size
            next++
        }
        return if (next == index) null else Number(total.toDouble(), next)
    }

    private fun unit(index: Int): Int? {
        val word = word(index) ?: return null
        return when {
            word.isIn(HOURS) -> 3600
            word.isIn(MINUTES) -> 60
            word.isIn(SECONDS) -> 1
            word.key.length < 5 -> null
            word.isLike(HOURS) -> 3600
            word.isLike(MINUTES) -> 60
            word.isLike(SECONDS) -> 1
            else -> null
        }
    }

    private class Part(val seconds: Double, val unit: Int, val next: Int)

    /** One length with its unit, starting exactly at [i]. */
    private fun part(i: Int): Part? {
        val word = word(i) ?: return null
        HALF_JOINED[word.key]?.let { return Part(it.toDouble(), if (it == 30) 1 else 60, i + 1) }
        if (word.isLike(HALF_JOINED.keys)) return Part(1800.0, 60, i + 1)
        if (word.isIn(HALF)) {
            val unit = unit(if (at(i + 1, A)) i + 2 else i + 1) ?: return null
            return Part(unit / 2.0, unit / 60, (if (at(i + 1, A)) i + 2 else i + 1) + 1)
        }
        if (word.isLike(ONE_AND_HALF)) return unit(i + 1)?.let { Part(it * 1.5, it, i + 2) }
        // "Quarter of an hour", "чверть години", and "kwadrans" on its own.
        val quarters = if (word.isLike(QUARTER)) 1 else if (at(i + 1, QUARTERS)) cardinal(i) else null
        if (quarters != null) {
            var next = if (word.isLike(QUARTER)) i + 1 else i + 2
            while (word(next)?.key == "of" || at(next, A)) next++
            if (unit(next) == 3600) return Part(quarters * 900.0, 60, next + 1)
            return if (word.key == "kwadrans" || word(i + 1)?.key == "kwadranse") Part(quarters * 900.0, 60, if (word.key == "kwadrans") i + 1 else i + 2) else null
        }
        val number = number(i)
        if (number != null) {
            unit(number.next)?.let { unit ->
                // "An hour and a half", "дві з половиною години" has its half before the unit.
                val half = halfAfter(number.next + 1)
                if (half != null) return Part((number.value + 0.5) * unit, unit, half)
                return Part(number.value * unit, unit, number.next + 1)
            }
            halfAfter(number.next)?.let { next -> unit(next)?.let { return Part((number.value + 0.5) * it, it, next + 1) } }
            return null
        }
        val start = if (at(i, A) && unit(i + 1) != null) i + 1 else i
        val unit = unit(start) ?: return null
        // "На сьому годину" is seven o'clock, not one hour.
        if (start == i && (!word.isIn(SINGLE) || word(i - 1)?.key in ORDINALS)) return null
        halfAfter(start + 1)?.let { return Part(1.5 * unit, unit, it) }
        return Part(unit.toDouble(), unit, start + 1)
    }

    /** Position after "and a half", "з половиною" or "i pół", if that is what stands at [i]. */
    private fun halfAfter(i: Int): Int? {
        if (!at(i, AND)) return null
        val next = if (at(i + 1, A)) i + 2 else i + 1
        val word = word(next) ?: return null
        // "І пів години" after hours is its own part, unless nothing follows the half.
        return if (word.key == fold("половиною") || word.isIn(HALF) && (unit(next + 1) == null || unit(i - 1) == null)) next + 1 else null
    }

    private fun duration(): Int? {
        var total = 0.0
        var smallest = Int.MAX_VALUE
        var i = 0
        var end = -1
        while (i < words.size) {
            val part = if (words[i].used) null else part(i)
            if (part == null) {
                i++
                continue
            }
            // A second length that is not a smaller unit is a second timer.
            if (part.unit >= smallest) unclear()
            if (end >= 0 && (end until i).any { !words[it].isIn(AND) }) unclear()
            total += part.seconds
            smallest = part.unit
            use(i until part.next)
            i = part.next
            end = i
            // "Годину двадцять": the minutes go without saying.
            val rest = number(if (at(i, AND)) i + 1 else i)
            if (part.unit == 3600 && part.seconds % 3600 == 0.0 && rest != null && rest.value in 1.0..59.0 && rest.value % 1 == 0.0 &&
                rest.next >= words.size
            ) {
                total += rest.value * 60
                use(i until rest.next)
                i = rest.next
                smallest = 60
            }
        }
        return if (end < 0) null else total.roundToInt()
    }

    // ── Clock times ──────────────────────────────────────────────────────────

    /** [exact] when the hour can only mean one half of the day. */
    private class Clock(val hour: Int, val minute: Int, val exact: Boolean)

    private fun hour(index: Int): Number? {
        val word = word(index) ?: return null
        ORDINALS[word.key]?.let { return Number(it.toDouble(), index + 1) }
        val second = word(index + 1)?.let { ORDINALS[it.key] }
        if (cardinal(index) == 20 && second in 1..3) return Number(20.0 + second!!, index + 2)
        if (word.key.length >= 7) ORDINALS.entries.filter { it.key.length >= 7 && distance(word.key, it.key, 1) <= 1 }
            .map { it.value }.distinct().singleOrNull()?.let { return Number(it.toDouble(), index + 1) }
        return number(index)?.takeIf { it.value % 1 == 0.0 && it.value in 0.0..23.0 && (it.digits == null || it.digits.length <= 2) }
    }

    /** "Пів на восьму", "wpół do ósmej", "half past seven", "za kwadrans ósma", "ten to eight". */
    private fun spokenHalfOrQuarter(): Clock? {
        fun clock(hour: Number, minutes: Int, from: Int): Clock? {
            if (hour.value !in 1.0..24.0) return null
            use(from until hour.next)
            val total = Math.floorMod(hour.value.toInt() * 60 + minutes, 24 * 60)
            return Clock(total / 60, total % 60, hour.value > 12)
        }
        for (i in words.indices) {
            val half = words[i].isIn(HALF_PAST)
            val on = word(i + 1)?.key
            if (half && (on == "на" || on == "do")) hour(i + 2)?.let { return clock(it, -30, i) }
            if (words[i].key == "half" && at(i + 1, PAST)) hour(i + 2)?.let { return clock(it, 30, i) }
            val length = if (words[i].isLike(QUARTER)) Number(15.0, i + 1)
            else number(i)?.takeIf { it.value in 1.0..29.0 && it.value % 1 == 0.0 } ?: continue
            val next = if (at(length.next, MINUTES)) length.next + 1 else length.next
            val minutes = length.value.toInt()
            if (words[i].isLike(QUARTER) && word(next)?.key == "на") hour(next + 1)?.let { return clock(it, minutes - 60, i) }
            if (at(next, PAST)) hour(next + 1)?.let { return clock(it, minutes, i) }
            if (word(next)?.key == "to") hour(next + 1)?.let { return clock(it, -minutes, i) }
            // "Za dziesięć ósma": only an ordinal, or "за десять хвилин" would match.
            if (i > 0 && words[i - 1].isIn(BEFORE) && word(next)?.key in ORDINALS) hour(next)?.let { return clock(it, -minutes, i - 1) }
        }
        return null
    }

    private fun time(probe: Boolean = false): Clock? {
        for (i in words.indices) {
            val word = words[i]
            if (word.used) continue
            val digits = CLOCK_DIGITS.matchEntire(word.text)
            if (digits != null) {
                val hour = digits.groupValues[1].toInt()
                val minute = digits.groupValues[2].toInt()
                if (hour > 23 || minute > 59) continue
                if (!probe) use(i..i)
                return Clock(hour, minute, hour > 12 || hour == 0 || digits.groupValues[1].startsWith("0"))
            }
            if (word.isIn(MIDNIGHT)) return Clock(0, 0, true).also { if (!probe) use(i..i) }
            if (word.isIn(NOON)) return Clock(12, 0, true).also { if (!probe) use(i..i) }
            val hour = hour(i) ?: continue
            var next = hour.next
            if (unit(next) == 3600 || at(next, CLOCK)) next++
            val minute = number(next)?.takeIf { it.value in 0.0..59.0 && it.value % 1 == 0.0 }
            if (minute != null) next = minute.next
            val announced = word.key in ORDINALS || word(hour.next - 1)?.key in ORDINALS || i > 0 && words[i - 1].isIn(AT) ||
                at(hour.next, CLOCK) || minute != null ||
                words.any { it.isIn(MORNING) || it.isIn(AFTERNOON) || it.isIn(EVENING) || it.isIn(NIGHT) }
            // A lone number ("timer for seven") could be minutes or hours.
            if (!announced) continue
            if (!probe) use(i until next)
            return Clock(hour.value.toInt(), minute?.value?.toInt() ?: 0, hour.value > 12 || hour.value == 0.0)
        }
        return null
    }

    private fun take(set: Set<String>): Boolean {
        val found = words.filter { !it.used && it.isIn(set) }
        found.forEach { it.used = true }
        return found.isNotEmpty()
    }

    private fun resolve(clock: Clock): ZonedDateTime {
        val dayAfter = words.indices.firstOrNull { words[it].key == "day" && word(it + 1)?.key == "after" && at(it + 2, TOMORROW) }
        if (dayAfter != null) use(dayAfter..dayAfter + 2)
        val days = if (dayAfter != null || take(AFTER_TOMORROW)) 2L else if (take(TOMORROW)) 1L else if (take(TODAY)) 0L else null
        val morning = take(MORNING)
        val afternoon = take(AFTERNOON)
        val evening = take(EVENING)
        val night = take(NIGHT)
        var hour = clock.hour
        var exact = clock.exact
        if (hour <= 12 && !exact) {
            exact = true
            when {
                morning -> if (hour == 12) hour = 0
                afternoon || evening -> if (hour < 12) hour += 12
                night -> if (hour == 12) hour = 0 else if (hour >= 9) hour += 12
                else -> exact = false
            }
        }
        fun moment(h: Int, plus: Long) = now.toLocalDate().plusDays(plus).atTime(LocalTime.of(h % 24, clock.minute)).atZone(now.zone)
        val candidates = when {
            days != null -> if (exact || days > 0) listOf(moment(hour, days)) else listOf(moment(hour, 0), moment(hour + 12, 0))
            exact -> listOf(moment(hour, 0), moment(hour, 1))
            // "О сьомій" is whichever seven o'clock comes first; the toast shows which.
            else -> listOf(moment(hour, 0), moment(hour + 12, if (hour == 12) 1 else 0), moment(hour, 1))
        }
        return candidates.filter { it.isAfter(now) }.minOrNull()
            ?: throw Exception("The target time must be in the future. Please record a new command.")
    }

    // ── Name ─────────────────────────────────────────────────────────────────

    private fun label(): String {
        val runs = ArrayList<MutableList<Word>>()
        var open = false
        for (word in words) {
            if (word.used) {
                open = false
                continue
            }
            if (!open) runs += ArrayList<Word>()
            runs.last() += word
            open = true
        }
        fun filler(word: Word) = word.isIn(FILLER) || word.isLike(TIMER) || word.text.length == 1 && !word.text[0].isDigit()
        val name = runs.map { run -> run.dropWhile(::filler).dropLastWhile(::filler) }.filter { it.isNotEmpty() }
            .joinToString(" ") { run -> run.joinToString(" ") { it.text } }
        return name.replaceFirstChar { it.uppercase() }.take(80).trim().ifEmpty { "Timer" }
    }

    private companion object {
        val TOKEN = Regex("\\d+(?:[.:,]\\d+)?|[\\p{L}][\\p{L}'’ʼ`‘]*")
        val MERIDIEM = Regex("(?<![\\p{L}])([ap])\\.?\\s?m\\b\\.?", RegexOption.IGNORE_CASE)
        val CLOCK_DIGITS = Regex("(\\d{1,2})[:.](\\d{2})")
    }
}
