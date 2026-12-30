package com.imheng.screencoach

/** The ready question for Claude. The user sees it in the Claude app before sending it, so it is in their language. */
object Question {
    fun text(goal: String, inKhmer: Boolean): String {
        val doing = goal.trim()
        return if (inKhmer) {
            (if (doing.isEmpty()) "" else "អ្វីដែលខ្ញុំកំពុងធ្វើ៖ $doing\n") +
                "សូមមើលរូបអេក្រង់ទូរស័ព្ទរបស់ខ្ញុំ ហើយប្រាប់រឿងមួយដែលសំខាន់បំផុតសម្រាប់ខ្ញុំ៖ កំហុស គ្រោះថ្នាក់ " +
                "ឬអ្វីដែលខ្ញុំគួរធ្វើបន្ទាប់។ សូមឆ្លើយជាភាសាខ្មែរ ខ្លីៗ មួយ ឬពីរប្រយោគ។ " +
                "បើរូបមិនច្បាស់ ឬអ្នកមិនប្រាកដ សូមប្រាប់ខ្ញុំត្រង់ៗ។"
        } else {
            (if (doing.isEmpty()) "" else "I am doing: $doing\n") +
                "Look at this picture of my phone screen and tell me the one most useful thing: a mistake, a danger, " +
                "or my best next move. Answer in one or two short sentences. If the picture is unclear or you are not " +
                "sure, tell me honestly."
        }
    }
}
