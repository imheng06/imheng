package com.imheng.screencoach;

import android.media.AudioFormat;
import android.speech.tts.SynthesisCallback;
import android.speech.tts.SynthesisRequest;
import android.speech.tts.TextToSpeech;
import android.speech.tts.TextToSpeechService;
import android.util.Log;

/** Stands in for the phone's voice. Writes what it says into the log for the test, and takes time for it like a voice. */
public class FakeMouth extends TextToSpeechService {
    static final String TAG = "FakeMouth";
    private static final int RATE = 16000;
    private volatile boolean stopped;

    @Override
    protected int onIsLanguageAvailable(String language, String country, String variant) {
        return language.equals("eng") || language.equals("khm") ? TextToSpeech.LANG_COUNTRY_AVAILABLE : TextToSpeech.LANG_NOT_SUPPORTED;
    }

    @Override
    protected String[] onGetLanguage() {
        return new String[] {"eng", "USA", ""};
    }

    @Override
    protected int onLoadLanguage(String language, String country, String variant) {
        return onIsLanguageAvailable(language, country, variant);
    }

    @Override
    protected void onStop() {
        stopped = true;
        Log.i(TAG, "interrupted");
    }

    @Override
    protected void onSynthesizeText(SynthesisRequest request, SynthesisCallback callback) {
        stopped = false;
        String text = request.getCharSequenceText().toString();
        Log.i(TAG, request.getLanguage() + " says: " + text);
        callback.start(RATE, AudioFormat.ENCODING_PCM_16BIT, 1);
        byte[] silence = new byte[Math.min(callback.getMaxBufferSize(), RATE / 5)];
        // About a tenth of a second for each letter.
        int parts = RATE * 2 / silence.length * Math.max(10, text.length()) / 10;
        for (int i = 0; i < parts && !stopped; i++) {
            if (callback.audioAvailable(silence, 0, silence.length) != TextToSpeech.SUCCESS) return;
        }
        callback.done();
    }
}
