package com.imheng.screencoach;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.RemoteException;
import android.speech.RecognitionService;
import android.speech.SpeechRecognizer;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Collections;

/**
 * Stands in for the phone's speech recognition. "Hears" what the test has put into a system property, with _ for spaces,
 * and gives a first word early like the real one.
 */
public class FakeEars extends RecognitionService {
    static final String HEARS = "debug.screencoach.hears";
    private final Handler handler = new Handler();

    @Override
    protected void onStartListening(Intent intent, Callback listener) {
        String words = heard().equals("nothing") ? "" : heard();
        handler.postDelayed(() -> run(() -> {
            if (words.equals("no permission")) {
                listener.error(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS);
                return;
            }
            if (words.equals("silence")) {
                for (int i = 0; i < 20; i++) listener.rmsChanged(-2f);
                listener.error(SpeechRecognizer.ERROR_SPEECH_TIMEOUT);
                return;
            }
            if (words.isEmpty()) {
                listener.error(SpeechRecognizer.ERROR_SPEECH_TIMEOUT);
                return;
            }
            listener.beginningOfSpeech();
            listener.partialResults(results(words.split(" ")[0]));
            handler.postDelayed(() -> run(() -> listener.results(results(words))), 1000);
        }), words.isEmpty() ? 5000 : 1500);
    }

    @Override
    protected void onStopListening(Callback listener) {
        handler.removeCallbacksAndMessages(null);
        run(() -> listener.results(results("I stopped early")));
    }

    @Override
    protected void onCancel(Callback listener) {
        handler.removeCallbacksAndMessages(null);
    }

    private static Bundle results(String words) {
        Bundle bundle = new Bundle();
        bundle.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, new ArrayList<>(Collections.singletonList(words)));
        return bundle;
    }

    private static String heard() {
        try (BufferedReader out = new BufferedReader(new InputStreamReader(
                Runtime.getRuntime().exec(new String[] {"getprop", HEARS}).getInputStream()))) {
            String line = out.readLine();
            return line == null ? "" : line.trim().replace('_', ' ');
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private interface Step {
        void run() throws RemoteException;
    }

    private static void run(Step step) {
        try {
            step.run();
        } catch (RemoteException e) {
            throw new IllegalStateException(e);
        }
    }
}
