/*
 * Copyright 2026 ElectroUndead.
 *
 * YKeyboard Voice: Morphe patches for Yandex Keyboard.
 * Licensed under the GNU General Public License v3.0; see LICENSE.
 */

package dev.electroundead.ykeyboardvoice.extension.yandexkeyboard.settings;

import android.app.Application;
import android.content.Context;
import android.content.res.Resources;
import android.widget.Toast;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Rows and screens that patches have switched off. At patch time the placeholders below are
 * filled with the comma-separated string-resource names of the hidden settings titles and the
 * blocked navigation routes; the patched settings code then asks {@link #isDisabledTitle} and
 * {@link #isBlockedRoute} before drawing a row. Tapping a hidden row shows {@link #toast()}.
 */
@SuppressWarnings("unused")
public final class DisabledSettings {

    private static final String DISABLED_MESSAGE = "Отключено патчем";

    /** Set by a patched row at its entry, read a few instructions later when it builds its root. */
    public static boolean lastDisabled;

    private static volatile Set<String> disabledTitles;
    private static volatile Set<String> blockedRoutes;

    private DisabledSettings() {
    }

    /** Placeholder replaced by the patch with the disabled titles' resource names. */
    private static String titleNames() {
        return "";
    }

    /** Placeholder replaced by the patch with the blocked routes. */
    private static String routeNames() {
        return "";
    }

    public static boolean isDisabledTitle(String title) {
        if (title == null) {
            return false;
        }
        Set<String> titles = disabledTitles;
        if (titles == null) {
            titles = resolveDisabledTitles();
            disabledTitles = titles;
        }
        return titles.contains(title);
    }

    public static boolean isBlockedRoute(String route) {
        if (route == null) {
            return false;
        }
        Set<String> routes = blockedRoutes;
        if (routes == null) {
            routes = new HashSet<>(Arrays.asList(routeNames().split(",")));
            routes.remove("");
            blockedRoutes = routes;
        }
        for (String blocked : routes) {
            if (route.equals(blocked) || route.startsWith(blocked + "/") || route.startsWith(blocked + "?")) {
                return true;
            }
        }
        return false;
    }

    public static void toast() {
        Context context = currentContext();
        if (context != null) {
            Toast.makeText(context, DISABLED_MESSAGE, Toast.LENGTH_SHORT).show();
        }
    }

    /** Click handler that only toasts. The patch registers it for the app's callback interfaces. */
    public static Object callback() {
        return new Callback();
    }

    private static Set<String> resolveDisabledTitles() {
        Set<String> resolved = new HashSet<>();
        Context context = currentContext();
        if (context == null) {
            return resolved;
        }
        Resources resources = context.getResources();
        for (String name : titleNames().split(",")) {
            if (name.isEmpty()) {
                continue;
            }
            int id = resources.getIdentifier(name, "string", context.getPackageName());
            if (id != 0) {
                resolved.add(resources.getString(id));
            }
        }
        return resolved;
    }

    private static Context currentContext() {
        try {
            Object application = Class.forName("android.app.ActivityThread")
                    .getMethod("currentApplication")
                    .invoke(null);
            return (Application) application;
        } catch (Exception ignored) {
            return null;
        }
    }

    /** {@code invoke()} for actions and {@code invoke(Object)} for switches. Named Callback: the patch references this exact type. */
    public static final class Callback {
        public Object invoke() {
            toast();
            return null;
        }

        public Object invoke(Object value) {
            toast();
            return null;
        }
    }
}
