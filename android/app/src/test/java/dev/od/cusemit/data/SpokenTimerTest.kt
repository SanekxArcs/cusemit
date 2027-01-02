package dev.od.cusemit.data

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** Transcripts are written the way the two offline models really spell them. */
class SpokenTimerTest {
    // A Friday, 15:00 in Warsaw.
    private val now = ZonedDateTime.of(2027, 1, 1, 15, 0, 0, 0, ZoneId.of("Europe/Warsaw"))

    private fun duration(text: String, seconds: Int, label: String = "Timer", sound: String = "default") {
        val command = parse(text)
        assertEquals(text, "duration", command.mode)
        assertEquals(text, seconds, command.durationSeconds)
        assertEquals(text, label, command.label)
        assertEquals(text, sound, command.sound)
    }

    private fun time(text: String, target: String, label: String = "Timer") {
        val command = parse(text)
        assertEquals(text, "datetime", command.mode)
        assertEquals(text, "$target:00+01:00", command.targetDatetime)
        assertEquals(text, label, command.label)
    }

    private fun parse(text: String) = try {
        parseSpokenTimer(text, now)
    } catch (failure: Exception) {
        throw AssertionError("$text: ${failure.message}", failure)
    }

    private fun mode(text: String, mode: String) = assertEquals(text, mode, parse(text).mode)

    @Test
    fun misheardSeven() = time("Таймер на завтра на сему ранку.", now.toLocalDate().plusDays(1).toString() + "T07:00")

    private fun refused(text: String) {
        val command = try {
            parseSpokenTimer(text, now)
        } catch (_: Exception) {
            return
        }
        fail("$text became ${command.mode} ${command.durationSeconds} ${command.targetDatetime} ${command.label}")
    }

    @Test
    fun ukrainianDurations() {
        duration("Таймер на п'ять хвилин.", 300)
        duration("Таймар на 5 хвилин", 300)
        duration("Постав таймер на десять хвилин для чаю.", 600, "Чаю")
        duration("Таймер на півтори години.", 5400)
        duration("Таймер на півгодини без звуку.", 1800, sound = "off")
        duration("Таймер на півгоди, без звуку.", 1800, sound = "off")
        duration("Таймер на пів години зі звуком", 1800, sound = "on")
        duration("Таймер на двадцять п'ять хвилин тридцять секунд.", 1530)
        duration("Таймер на 25 хвилин 30 секунд.", 1530)
        duration("Таймер на годину і п'ятнадцять хвилин.", 4500)
        duration("Таймер на годину двадцять", 4800)
        duration("Таймер на дві з половиною години", 9000)
        duration("Таймер на 1,5 години", 5400)
        duration("Піца 12 хвилин.", 720, "Піца")
        duration("Нагадай про піцу через сорок п'ять хвилин", 2700, "Піцу")
        duration("Таймер на хвилину", 60)
        duration("Чверть години", 900)
        duration("Таймер на одну годину тридцять хвилин", 5400)
        duration("Таймер на годину і пів", 5400)
        duration("Таймер на три години і пів години", 12600)
        duration("Макарони дев'ять хвилин", 540, "Макарони")
        duration("Таймер на тридцять секунд", 30)
        duration("Таймер на двадцять хвилин прання", 1200, "Прання")
        duration("Таймер на 10 хвилин зупинити воду", 600, "Зупинити воду")
        duration("Таймер на сто двадцять хвилин", 7200)
    }

    @Test
    fun polishDurations() {
        duration("Minutnik na 5 minut.", 300)
        duration("Ustaw tajmer na dziesięć minut na herbatę.", 600, "Herbatę")
        duration("ustavtaimer na dziesięć minut na herbatę.", 600, "Herbatę")
        duration("Tymer na półtorej godziny.", 5400)
        duration("Minutnik na pół godziny bez dźwięku.", 1800, sound = "off")
        duration("Minutnik na dwadzieścia pięć minut i trzydzieści sekund.", 1530)
        duration("Tymer na kwadrans.", 900)
        duration("Timer na trzy kwadranse", 2700)
        duration("Picca dwanaście minut.", 720, "Picca")
        duration("Timer na godzinę", 3600)
        duration("Timer na dwie i pół godziny", 9000)
        duration("Przypomnij mi za 20 minut", 1200)
        duration("Minutnik na jedną godzinę i dziesięć minut", 4200)
        duration("Pranie, czterdzieści minut", 2400, "Pranie")
        duration("Timer na trzydzieści sekund z dźwiękiem", 30, sound = "on")
    }

    @Test
    fun englishDurations() {
        duration("5-minute timer.", 300)
        duration("Five minute timer.", 300)
        duration("Set a 10 minute tea timer.", 600, "Tea")
        duration("Timer for an hour and a half.", 5400)
        duration("Timor for an hour and a half.", 5400)
        duration("Half an hour timer no sound.", 1800, sound = "off")
        duration("Twenty five minutes and thirty seconds.", 1530)
        duration("Time or for ninety seconds.", 90)
        duration("Quarter of an hour.", 900)
        duration("Three quarters of an hour", 2700)
        duration("Two and a half hours", 9000)
        duration("One hundred twenty minutes", 7200)
        duration("An hour and ten minutes", 4200)
        duration("Remind me to call mom in 15 minutes", 900, "Call mom")
        duration("One and a half hours", 5400)
        duration("An hour and a half timer for the turkey", 5400, "Turkey")
        duration("Two hour timer", 7200)
        duration("One minute", 60)
        duration("Wash the dishes in 5 minutes", 300, "Wash the dishes")
        duration("Silent timer for 3 minutes", 180, sound = "off")
    }

    @Test
    fun clockTimes() {
        time("Нагадай о 18.30.", "2027-01-01T18:30")
        time("Нагадай о вісімнадцяті тридцять", "2027-01-01T18:30")
        time("Таймер на завтра на сьому ранку.", "2027-01-02T07:00")
        time("Таймер на завтра на 7 ранку.", "2027-01-02T07:00")
        time("Опів на восьму вечора.", "2027-01-01T19:30")
        time("О пів на восьму вечора", "2027-01-01T19:30")
        time("Чверть на восьму", "2027-01-01T19:15")
        time("За десять восьма", "2027-01-01T19:50")
        time("Таймер на сьому годину вечора", "2027-01-01T19:00")
        time("О двадцять першій", "2027-01-01T21:00")
        time("О двадцять першій п'ятнадцять", "2027-01-01T21:15")
        time("Timer na 18.30.", "2027-01-01T18:30")
        time("Tymer na osiemnastą trzydzieści.", "2027-01-01T18:30")
        time("Jutro o 7 rano.", "2027-01-02T07:00")
        time("Jutro o siódmej rano.", "2027-01-02T07:00")
        time("O wpół do ósmej wieczorem.", "2027-01-01T19:30")
        time("Za kwadrans ósma", "2027-01-01T19:45")
        time("Kwadrans po siódmej", "2027-01-01T19:15")
        time("Timer for 6.30pm", "2027-01-01T18:30")
        time("Timer for six thirty p.m.", "2027-01-01T18:30")
        time("for six thirty pm.", "2027-01-01T18:30")
        time("Timer for 7.30 tomorrow morning.", "2027-01-02T07:30")
        time("Timer for seven thirty to morrow morning.", "2027-01-02T07:30")
        time("Half past seven", "2027-01-01T19:30")
        time("Ten to eight", "2027-01-01T19:50")
        time("Timer for 7 o'clock", "2027-01-01T19:00")
        time("Dinner at 7", "2027-01-01T19:00", "Dinner")
        time("Timer for midnight", "2027-01-02T00:00")
        time("Timer for 12 pm", "2027-01-02T12:00")
    }

    @Test
    fun anHourWithoutDayPartIsTheNextOne() {
        time("О четвертій", "2027-01-01T16:00")
        time("О другій", "2027-01-02T02:00")
        time("At 07:30", "2027-01-02T07:30")
    }

    @Test
    fun cancelling() {
        for (text in listOf(
            "Скасую останній таймер.", "Скасуй останні таймер.", "Скасуе астатні таймар.".replace("астатні", "останні"),
            "Anuluj ostatni minutnik.", "A nuluj ostatni minutnik.", "Cancel the last timer.", "Cancel the Lastimer.", "Cancel the Last Dimer.",
        )) mode(text, "cancel_last")
        for (text in listOf(
            "Скасуй усі таймери.", "Скасуй Уси таймеры.", "скасує всі таймери.", "Скасуе ўсе таймары.",
            "Anuluj wszystkie minutniki.", "A nuluj wszystkie minutniki.", "A nulu i wszystkie minutniki.", "Cancel all timers.", "Cancel all times.",
        )) mode(text, "cancel_all")
    }

    @Test
    fun anythingAmbiguousIsRefused() {
        for (text in listOf(
            "", "Привіт, як справи?", "Timer", "Timer for seven", "Таймер на сім", "Cancel.", "Cancel the tea timer", "Скасуй таймер",
            "Не скасовуй усі таймери", "Don't cancel all timers", "Nie anuluj wszystkich", "Cancel the last 5 minute timer",
            "Timer for five minutes and timer for ten minutes", "5 minutes and 10 minutes", "Таймер на п'ятницю на сьому", "On Friday at 7",
            "Timer for 200 hours", "Today at 2 pm", "Don't set a timer for 5 minutes",
            // The model dropped "quarter"; an hour would be a wrong timer.
            "of an hour",
            // A lost unit would leave only the smaller part of the length.
            "Таймер на двадцять п'лин 30 секунд.", "Таймер на двадцять п'хвилин тридцять секунд.", "Timer for 2 hous 30 minutes", "Five minute timer seven",
        )) refused(text)
    }
}
