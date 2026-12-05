package com.careflux.build;

import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Prepares the debug google-services.json manifest cleanly from local developer
 * configuration or CI environment secrets without embedding credentials in source control.
 */
public abstract class PrepareDebugFirebaseConfigTask extends DefaultTask {

    private static final String PINNED_PROJECT_ID = "gen-lang-client-0437874007";
    private static final String PINNED_MOBILE_SDK_APP_ID = "1:214615316254:android:629c3a20ba99e292a19b0f";
    private static final String PINNED_PACKAGE_NAME = "com.aistudio.pharmacytracker.kbnywx";

    private static final Set<String> PLACEHOLDER_VALUES = Set.of(
        "YOUR_FIREBASE_API_KEY",
        "YOUR_GEMINI_API_KEY",
        "YOUR_GOOGLE_API_KEY",
        "YOUR_WEB_CLIENT_ID",
        "CHANGE_ME",
        "PLACEHOLDER",
        "REPLACE_ME"
    );

    private static final Pattern CURRENT_KEY_PATTERN =
        Pattern.compile("(\"current_key\"\\s*:\\s*\")([^\"]*)(\")");
    private static final Pattern WEB_CLIENT_ID_PATTERN =
        Pattern.compile("(\"client_id\"\\s*:\\s*\")([^\"]+)(\"\\s*,\\s*\"client_type\"\\s*:\\s*3)");

    @Input
    public abstract Property<String> getGoogleApiKeyProject();

    @Input
    public abstract Property<String> getGoogleApiKeyEnvironment();

    @Input
    public abstract Property<String> getGoogleApiKeySystem();

    @Input
    public abstract Property<String> getFirebaseApiKeyProject();

    @Input
    public abstract Property<String> getFirebaseApiKeyEnvironment();

    @Input
    public abstract Property<String> getFirebaseApiKeySystem();

    @Input
    public abstract Property<String> getWebClientIdProject();

    @Input
    public abstract Property<String> getWebClientIdEnvironment();

    @Input
    public abstract Property<String> getWebClientIdSystem();

    @InputFiles
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getRootEnvFiles();

    @InputFiles
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getAppEnvFiles();

    @InputFiles
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getBaseGoogleServicesFiles();

    @OutputFile
    public abstract RegularFileProperty getDebugGoogleServicesFile();

    @TaskAction
    public void prepare() throws IOException {
        Map<String, String> envEntries = loadEnvEntries();

        String resolvedApiKey = firstValidValue(
            getFirebaseApiKeyProject().getOrElse(""),
            getFirebaseApiKeySystem().getOrElse(""),
            getFirebaseApiKeyEnvironment().getOrElse(""),
            envEntries.get("FIREBASE_API_KEY"),
            getGoogleApiKeyProject().getOrElse(""),
            getGoogleApiKeySystem().getOrElse(""),
            getGoogleApiKeyEnvironment().getOrElse(""),
            envEntries.get("GOOGLE_API_KEY")
        );

        String resolvedWebClientId = firstValidValue(
            getWebClientIdProject().getOrElse(""),
            getWebClientIdSystem().getOrElse(""),
            getWebClientIdEnvironment().getOrElse(""),
            envEntries.get("GOOGLE_WEB_CLIENT_ID")
        );

        File baseFile = resolveFirstExistingFile(getBaseGoogleServicesFiles());
        if (baseFile == null || !baseFile.isFile()) {
            throw new GradleException(
                "Firebase configuration invalid: base app/google-services.json was not found."
            );
        }

        String baseJson = Files.readString(baseFile.toPath(), StandardCharsets.UTF_8);
        validatePinnedIdentifiers(baseJson, "app/google-services.json");

        File debugFile = getDebugGoogleServicesFile().get().getAsFile();
        if (resolvedApiKey == null) {
            if (debugFile.isFile()) {
                String existingDebugJson = Files.readString(debugFile.toPath(), StandardCharsets.UTF_8);
                validatePinnedIdentifiers(existingDebugJson, debugFile.getPath());
                String existingKey = extractCurrentKey(existingDebugJson);
                if (isUsableValue(existingKey)) {
                    getLogger().lifecycle(
                        "Preserving existing developer-local debug Firebase config at {}",
                        debugFile.getPath()
                    );
                    return;
                }
            }
            throw new GradleException(
                "Firebase configuration invalid: FIREBASE_API_KEY or GOOGLE_API_KEY was not supplied "
                    + "via Gradle property, system property, environment variable, or .env."
            );
        }

        Matcher keyMatcher = CURRENT_KEY_PATTERN.matcher(baseJson);
        if (!keyMatcher.find()) {
            throw new GradleException(
                "Firebase configuration invalid: current_key entry missing in base google-services.json."
            );
        }
        String preparedJson = keyMatcher.replaceFirst(
            Matcher.quoteReplacement(keyMatcher.group(1) + escapeJsonString(resolvedApiKey) + keyMatcher.group(3))
        );

        if (resolvedWebClientId != null) {
            Matcher webClientMatcher = WEB_CLIENT_ID_PATTERN.matcher(preparedJson);
            if (webClientMatcher.find()) {
                preparedJson = webClientMatcher.replaceAll(
                    Matcher.quoteReplacement(
                        webClientMatcher.group(1) + escapeJsonString(resolvedWebClientId) + webClientMatcher.group(3)
                    )
                );
            }
        }

        validatePinnedIdentifiers(preparedJson, debugFile.getPath());

        File parentDir = debugFile.getParentFile();
        if (parentDir != null && !parentDir.exists() && !parentDir.mkdirs()) {
            throw new GradleException(
                "Firebase configuration invalid: unable to create directory " + parentDir.getAbsolutePath()
            );
        }

        if (debugFile.isFile()) {
            String currentContent = Files.readString(debugFile.toPath(), StandardCharsets.UTF_8);
            if (currentContent.equals(preparedJson)) {
                return;
            }
        }
        Files.writeString(debugFile.toPath(), preparedJson, StandardCharsets.UTF_8);
    }

    private void validatePinnedIdentifiers(String jsonContent, String sourceLabel) {
        if (!jsonContent.contains(PINNED_PROJECT_ID)
            || !jsonContent.contains(PINNED_MOBILE_SDK_APP_ID)
            || !jsonContent.contains(PINNED_PACKAGE_NAME)) {
            throw new GradleException(
                "Firebase configuration invalid: pinned Careflux Firebase identifiers do not match in " + sourceLabel
            );
        }
    }

    private static String extractCurrentKey(String jsonContent) {
        Matcher matcher = CURRENT_KEY_PATTERN.matcher(jsonContent);
        if (!matcher.find()) {
            return "";
        }
        return matcher.group(2);
    }

    private Map<String, String> loadEnvEntries() throws IOException {
        Map<String, String> entries = new LinkedHashMap<>();
        // Root .env first, app .env overrides if present.
        readEnvCollection(getRootEnvFiles(), entries);
        readEnvCollection(getAppEnvFiles(), entries);
        return entries;
    }

    private static void readEnvCollection(ConfigurableFileCollection files, Map<String, String> target)
        throws IOException {
        for (File file : files.getFiles()) {
            if (!file.isFile()) {
                continue;
            }
            for (String rawLine : Files.readAllLines(file.toPath(), StandardCharsets.UTF_8)) {
                String line = rawLine.trim();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                if (line.startsWith("export ")) {
                    line = line.substring("export ".length()).trim();
                }
                int equalsIdx = line.indexOf('=');
                if (equalsIdx <= 0) {
                    continue;
                }
                String key = line.substring(0, equalsIdx).trim();
                String value = unquote(line.substring(equalsIdx + 1).trim());
                if (!key.isEmpty() && !value.isEmpty()) {
                    target.put(key, value);
                }
            }
        }
    }

    private static File resolveFirstExistingFile(ConfigurableFileCollection collection) {
        for (File file : collection.getFiles()) {
            if (file.isFile()) {
                return file;
            }
        }
        return null;
    }

    private static String firstValidValue(String... candidates) {
        for (String candidate : candidates) {
            if (isUsableValue(candidate)) {
                return candidate.trim();
            }
        }
        return null;
    }

    private static boolean isUsableValue(String candidate) {
        if (candidate == null) {
            return false;
        }
        String trimmed = candidate.trim();
        return !trimmed.isEmpty() && !PLACEHOLDER_VALUES.contains(trimmed);
    }

    private static String unquote(String value) {
        if (value.length() >= 2
            && ((value.startsWith("\"") && value.endsWith("\""))
                || (value.startsWith("'") && value.endsWith("'")))) {
            return value.substring(1, value.length() - 1).trim();
        }
        return value;
    }

    private static String escapeJsonString(String raw) {
        return raw.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
