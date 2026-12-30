/*
 * Copyright 2026 ElectroUndead.
 *
 * YKeyboard Voice: Morphe patches for Yandex Keyboard.
 * Licensed under the GNU General Public License v3.0; see LICENSE.
 */

package dev.electroundead.ykeyboardvoice.extension.voice;

/**
 * Pure-Java prefix-diff synchronization for "Stream -> Direct into field" dictation.
 * Computes the minimal delta from text already committed in the active phrase and
 * verifies the suffix before the cursor before deleting anything.
 */
final class DirectStreamEditorSync {
    static final class EditPlan {
        final int deleteChars;
        final String appendText;
        final String nextCommitted;

        EditPlan(int deleteChars, String appendText, String nextCommitted) {
            this.deleteChars = deleteChars;
            this.appendText = appendText;
            this.nextCommitted = nextCommitted;
        }

        boolean isNoOp() {
            return deleteChars == 0 && appendText.isEmpty();
        }
    }

    private String committed = "";

    void reset() {
        committed = "";
    }

    String getCommitted() {
        return committed;
    }

    int getCommittedLength() {
        return committed.length();
    }

    EditPlan planUpdate(String rawTarget, String actualBeforeCursor) {
        String target = rawTarget == null ? "" : rawTarget;
        if (target.isEmpty() || target.equals(committed)) {
            return new EditPlan(0, "", committed);
        }
        int lcp = longestCommonPrefix(committed, target);
        int deleteCount = committed.length() - lcp;
        String append = target.substring(lcp);

        if (deleteCount > 0) {
            String expectedSuffix = committed.substring(lcp);
            if (actualBeforeCursor == null || !actualBeforeCursor.endsWith(expectedSuffix)) {
                if (actualBeforeCursor != null && actualBeforeCursor.endsWith(target)) {
                    committed = target;
                }
                return new EditPlan(0, "", committed);
            }
        }
        committed = target;
        return new EditPlan(deleteCount, append, committed);
    }

    int planCancelDelete(String actualBeforeCursor) {
        String prev = committed;
        committed = "";
        if (prev.isEmpty() || actualBeforeCursor == null) {
            return 0;
        }
        return actualBeforeCursor.endsWith(prev) ? prev.length() : 0;
    }

    static int longestCommonPrefix(String a, String b) {
        int max = Math.min(a.length(), b.length());
        int i = 0;
        while (i < max && a.charAt(i) == b.charAt(i)) {
            i++;
        }
        return i;
    }
}
