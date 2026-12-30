package com.imheng.screencoach

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuestionTest {
    @Test fun `the question names the goal and the language`() {
        val khmer = Question.text(" Mobile Legends ", inKhmer = true)
        assertTrue(khmer, khmer.startsWith("អ្វីដែលខ្ញុំកំពុងធ្វើ៖ Mobile Legends\n") && khmer.contains("ភាសាខ្មែរ"))
        val english = Question.text("Mobile Legends", inKhmer = false)
        assertTrue(english, english.startsWith("I am doing: Mobile Legends\n"))
        assertFalse(Question.text("", inKhmer = false).contains("I am doing"))
    }

    @Test fun `the message for a call names the connector's tool, the goal and the language`() {
        val khmer = Question.call(" Mobile Legends ", inKhmer = true)
        assertTrue(khmer, khmer.contains("talk tool") && khmer.contains("I am doing: Mobile Legends.") && khmer.endsWith("Speak Khmer with me."))
        val english = Question.call("", inKhmer = false)
        assertFalse(english, english.contains("I am doing") || english.contains("Khmer"))
    }
}
