package com.netspeed.xposed;

import java.util.Calendar;

/** Words for the Discipline screens: firm and gentle lines, Marathi words, urge actions. */
final class DiscText {
    private DiscText() {
    }

    static final String PLEDGE = "Every woman is someone's sister or daughter. I will look with respect, "
            + "keep my mind on my goals and control my desires. I honour my parents and stay loyal to my fiancee.";

    static final String[] FIRM = {
            "Discipline is choosing what you want most over what you want now.",
            "Every woman is someone's sister or daughter. See her that way.",
            "A clean mind is the first thing a focused day needs.",
            "Your vow is not a decoration. Live it today.",
            "The urge is a wave. It peaks and it passes. You don't have to follow it.",
            "Your parents gave up a lot for your future. Give them a reason to be proud.",
            "Eyes down, mind up. Look at your goals, not at distractions.",
            "One more clean day is one more day closer to Done.",
            "Real strength is saying no quietly, when nobody is watching.",
            "The man standing at the Pavana Dam is built by today's choices.",
            "Study now, rest later. Exams don't wait for urges.",
            "Loyalty is a daily decision, not a one-time promise.",
            "Control your desires and they become energy for your work.",
            "Respect starts with the eyes. Keep them clean.",
            "Small promises kept every day build the person you want to be.",
            "Your future family is watching the man you are today, even if they don't know it yet.",
    };

    static final String[] GENTLE = {
            "A slip doesn't erase your progress. Get up and start again.",
            "Be patient with yourself. Every day you try counts.",
            "You are not your worst day. Come back to the plan.",
            "Progress is not a straight line. Keep walking.",
            "Rest is not failure. Sleep well and begin fresh tomorrow.",
            "Missed a task? Do the next one. Don't give up the whole day.",
            "What matters is that you came back. Do the next right thing.",
    };

    static final String[][] MARATHI = {
            {"नमस्कार", "namaskār", "hello"},
            {"धन्यवाद", "dhanyavād", "thank you"},
            {"कसे आहात?", "kase āhāt?", "how are you?"},
            {"मी ठीक आहे", "mī ṭhīk āhe", "I am fine"},
            {"पाणी", "pāṇī", "water"},
            {"जेवण", "jevaṇ", "meal"},
            {"घर", "ghar", "home"},
            {"आई", "āī", "mother"},
            {"बाबा", "bābā", "father"},
            {"बहीण", "bahīṇ", "sister"},
            {"भाऊ", "bhāū", "brother"},
            {"मित्र", "mitra", "friend"},
            {"काम", "kām", "work"},
            {"वेळ", "veḷ", "time"},
            {"आज", "āj", "today"},
            {"उद्या", "udyā", "tomorrow"},
            {"काल", "kāl", "yesterday"},
            {"रस्ता", "rastā", "road"},
            {"डोंगर", "ḍoṅgar", "hill"},
            {"धरण", "dharaṇ", "dam"},
            {"नदी", "nadī", "river"},
            {"चांगले", "chāṅgle", "good"},
            {"कृपया", "kṛpayā", "please"},
            {"माफ करा", "māf karā", "sorry"},
            {"किती?", "kitī?", "how much?"},
            {"कुठे?", "kuṭhe?", "where?"},
            {"पुन्हा सांगा", "punhā sāṅgā", "please say it again"},
            {"मला समजले", "malā samajle", "I understood"},
            {"आभारी आहे", "ābhārī āhe", "I am grateful"},
            {"शुभ प्रभात", "shubh prabhāt", "good morning"},
    };

    static final String[] URGE_ACTIONS = {
            "Do 20 pushups right now",
            "Drink a full glass of water",
            "Step outside and walk for 10 minutes",
            "Wash your face and stand in fresh air",
            "Call or message someone in your family",
            "Read two pages of your study book",
            "Write down what you are feeling",
            "Solve one practice problem in Python or C++",
            "Tidy your room for 10 minutes",
            "Look at the photos of what you are working for",
            "Do 10 minutes of Marathi practice",
            "Go for a short jog",
    };

    static int dayIndex() {
        return Calendar.getInstance().get(Calendar.DAY_OF_YEAR);
    }

    static String thought(boolean gentle) {
        String[] a = gentle ? GENTLE : FIRM;
        return a[dayIndex() % a.length];
    }

    static String[] marathi() {
        return MARATHI[dayIndex() % MARATHI.length];
    }
}
