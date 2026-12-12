package io.github.hiresbt;

import java.util.Locale;

/** Sprache: Deutsch, wenn das System Deutsch ist, sonst Englisch. */
final class L {

    private L() {
    }

    static boolean de() {
        return "de".equals(Locale.getDefault().getLanguage());
    }

    static String t(String en, String de) {
        return de() ? de : en;
    }

    static Locale numbers() {
        return de() ? Locale.GERMANY : Locale.US;
    }
}
