package org.ungoogled.car;

import android.content.Intent;
import android.net.Uri;
import android.net.UrlQuerySanitizer;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.car.app.CarAppService;
import androidx.car.app.CarContext;
import androidx.car.app.Screen;
import androidx.car.app.Session;
import androidx.car.app.validation.HostValidator;

/**
 * Experimental: Maps as a Car App Library navigation app, so Android Auto lists it (it does not list
 * a re-signed Maps through Maps' own projection service). Step 1: show that the host accepts the app
 * and hands over a Surface.
 */
public final class MapsCarAppService extends CarAppService {
    private static final String MAPS_NAVIGATE = "android.intent.action.NAVIGATE";

    @NonNull
    @Override
    public HostValidator createHostValidator() {
        // The host of a sideloaded app is Android Auto itself; accept any host while this is a probe.
        return HostValidator.ALLOW_ALL_HOSTS_VALIDATOR;
    }

    @NonNull
    @Override
    public Session onCreateSession() {
        return new Session() {
            private MapsCarScreen screen;

            @NonNull
            @Override
            public Screen onCreateScreen(@NonNull Intent intent) {
                screen = new MapsCarScreen(getCarContext());
                onNewIntent(intent);
                return screen;
            }

            @Override
            public void onNewIntent(@NonNull Intent intent) {
                if (screen == null) return;
                if (isStopNavigation(intent)) {
                    Log.i("UA-CAR-NAV", "Received voice intent to stop navigation");
                    screen.stopNavigation();
                    return;
                }
                Intent destination = projectedNavigation(intent);
                if (destination != null) screen.navigate(destination);
            }
        };
    }

    private static boolean isStopNavigation(Intent intent) {
        Uri data = intent.getData();
        if (data == null) return false;
        String action = intent.getAction();
        if ("geo.action".equals(data.getScheme())) {
            return Intent.ACTION_VIEW.equals(action)
                    && "exit_navigation".equals(new UrlQuerySanitizer(data.toString()).getValue("act"));
        }
        // Android Auto can rewrite VIEW to NAVIGATE for Gemini's Maps-specific EXIT_NAVIGATION command.
        return (Intent.ACTION_VIEW.equals(action) || CarContext.ACTION_NAVIGATE.equals(action))
                && "google.maps".equals(data.getScheme()) && "maps.google.com".equals(data.getAuthority())
                && "/".equals(data.getPath()) && "9".equals(data.getQueryParameter("act"));
    }

    /** Translate the host's action to the one Maps' own car UI understands. */
    private static Intent projectedNavigation(Intent intent) {
        Uri destination = intent.getData();
        if (destination == null || destination.getSchemeSpecificPart().isEmpty()) return null;
        String action = intent.getAction();
        if ("geo".equals(destination.getScheme())
                && (CarContext.ACTION_NAVIGATE.equals(action) || MAPS_NAVIGATE.equals(action))) {
            return new Intent(MAPS_NAVIGATE, destination);
        }
        if ("google.navigation".equals(destination.getScheme()) && Intent.ACTION_VIEW.equals(action)) {
            return new Intent(Intent.ACTION_VIEW, destination);
        }
        return null;
    }
}
