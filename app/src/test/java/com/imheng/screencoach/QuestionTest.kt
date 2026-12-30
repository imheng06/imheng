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
}
