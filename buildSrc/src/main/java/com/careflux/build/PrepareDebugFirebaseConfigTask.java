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
import org.gradle.work.DisableCachingByDefault;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Creates the ignored debug Google Services file from build-time credentials.
 *
 * This task is deliberately not cacheable because its output contains a Firebase
 * API key. It runs only as a dependency of Android debug build tasks; backend-only
 * tasks can configure the app project without resolving credentials or touching files.
 */
@DisableCachingByDefault(because = "The generated Google Services file contains a build-time API key.")
public abstract class PrepareDebugFirebaseConfigTask extends DefaultTask {
    private static final String PROJECT_ID = "gen-lang-client-0437874007";
    private static final String PROJECT_NUMBER = "214615316254";
    private static final String MOBILE_SDK_APP_ID = "1:214615316254:android:629c3a20ba99e292a19b0f";
    private static final String APPLICATION_ID = "com.aistudio.pharmacytracker.kbnywx";
    private static final String DEFAULT_WEB_CLIENT_ID = "000000000000-ci-placeholder.apps.googleusercontent.com";

    @Input public abstract Property<String> getGoogleApiKeyProject();
    @Input public abstract Property<String> getGoogleApiKeyEnvironment();
    @Input public abstract Property<String> getGoogleApiKeySystem();
    @Input public abstract Property<String> getFirebaseApiKeyProject();
    @Input public abstract Property<String> getFirebaseApiKeyEnvironment();
    @Input public abstract Property<String> getFirebaseApiKeySystem();
    @Input public abstract Property<String> getWebClientIdProject();
    @Input public abstract Property<String> getWebClientIdEnvironment();
    @Input public abstract Property<String> getWebClientIdSystem();

    // @InputFiles ignores absent paths but tracks their appearance and contents.
    // This supports local builds where credentials come from environment variables
    // and no checked-in google-services.json or app/.env is present.
    @InputFiles
    @PathSensitive(PathSensitivity.NONE)
    public abstract ConfigurableFileCollection getRootEnvFiles();

    @InputFiles
    @PathSensitive(PathSensitivity.NONE)
    public abstract ConfigurableFileCollection getAppEnvFiles();

    @InputFiles
    @PathSensitive(PathSensitivity.NONE)
    public abstract ConfigurableFileCollection getBaseGoogleServicesFiles();

    @OutputFile
    public abstract RegularFileProperty getDebugGoogleServicesFile();

    @TaskAction
    public void prepare() {
        Properties rootProperties = loadProperties(firstExistingFile(getRootEnvFiles()));
        Properties appProperties = loadProperties(firstExistingFile(getAppEnvFiles()));

        // Preserve the previous resolution precedence: GOOGLE_API_KEY first, then
        // FIREBASE_API_KEY; within each key, project property, environment, system
        // property, root .env, then app/.env.
        String apiKey = firstUsable(
                getGoogleApiKeyProject().getOrNull(),
                getGoogleApiKeyEnvironment().getOrNull(),
                getGoogleApiKeySystem().getOrNull(),
                rootProperties.getProperty("GOOGLE_API_KEY"),
                appProperties.getProperty("GOOGLE_API_KEY"),
                getFirebaseApiKeyProject().getOrNull(),
                getFirebaseApiKeyEnvironment().getOrNull(),
                getFirebaseApiKeySystem().getOrNull(),
                rootProperties.getProperty("FIREBASE_API_KEY"),
                appProperties.getProperty("FIREBASE_API_KEY")
        );

        File output = getDebugGoogleServicesFile().get().getAsFile();
        File base = firstExistingFile(getBaseGoogleServicesFiles());

        if (apiKey == null) {
            try {
                if (output.exists() && !Files.deleteIfExists(output.toPath())) {
                    throw new GradleException("FATAL: Could not remove stale generated debug Google Services configuration.");
                }
            } catch (IOException exception) {
                throw new GradleException("FATAL: Could not remove stale generated debug Google Services configuration.", exception);
            }
            validateGoogleServicesFile(base);
            getLogger().lifecycle("Using the checked-in/base Google Services configuration for the debug variant.");
            return;
        }

        String webClientId = firstUsable(
                getWebClientIdProject().getOrNull(),
                getWebClientIdEnvironment().getOrNull(),
                getWebClientIdSystem().getOrNull(),
                rootProperties.getProperty("GOOGLE_WEB_CLIENT_ID"),
                appProperties.getProperty("GOOGLE_WEB_CLIENT_ID")
        );
        if (webClientId == null) {
            webClientId = DEFAULT_WEB_CLIENT_ID;
        }

        try {
            String template = base != null && base.isFile()
                    ? Files.readString(base.toPath(), StandardCharsets.UTF_8)
                    : createTemplate(webClientId);

            Pattern keyPattern = Pattern.compile("\"current_key\"\\s*:\\s*\"[^\"]*\"");
            Matcher matcher = keyPattern.matcher(template);
            if (!matcher.find()) {
                throw new GradleException("FATAL: Firebase configuration invalid: api_key.current_key field is missing.");
            }
            String generated = matcher.replaceAll(Matcher.quoteReplacement("\"current_key\": " + jsonString(apiKey)));

            File parent = output.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory()) {
                throw new GradleException("FATAL: Could not create debug Google Services configuration directory.");
            }
            Files.writeString(output.toPath(), generated, StandardCharsets.UTF_8);
            validateGoogleServicesFile(output);
            getLogger().lifecycle("Prepared and validated ignored debug Google Services configuration from build-time credentials.");
        } catch (IOException exception) {
            throw new GradleException("FATAL: Could not prepare debug Google Services configuration.", exception);
        }
    }

    private static File firstExistingFile(ConfigurableFileCollection files) {
        return files.getFiles().stream()
                .filter(File::isFile)
                .findFirst()
                .orElse(null);
    }

    private static Properties loadProperties(File file) {
        Properties properties = new Properties();
        if (file == null || !file.isFile()) {
            return properties;
        }
        try (InputStream input = Files.newInputStream(file.toPath())) {
            properties.load(input);
            return properties;
        } catch (IOException exception) {
            throw new GradleException("FATAL: Could not read local Firebase properties file: " + file.getName(), exception);
        }
    }

    private static String firstUsable(String... values) {
        for (String value : values) {
            if (value == null) {
                continue;
            }
            String trimmed = value.trim();
            if (!trimmed.isEmpty() && !trimmed.startsWith("YOUR_")) {
                return trimmed;
            }
        }
        return null;
    }

    private static String createTemplate(String webClientId) {
        return "{\n" +
                "  \"project_info\": {\n" +
                "    \"project_number\": \"" + PROJECT_NUMBER + "\",\n" +
                "    \"project_id\": \"" + PROJECT_ID + "\",\n" +
                "    \"storage_bucket\": \"" + PROJECT_ID + ".firebasestorage.app\"\n" +
                "  },\n" +
                "  \"client\": [{\n" +
                "    \"client_info\": {\n" +
                "      \"mobilesdk_app_id\": \"" + MOBILE_SDK_APP_ID + "\",\n" +
                "      \"android_client_info\": { \"package_name\": \"" + APPLICATION_ID + "\" }\n" +
                "    },\n" +
                "    \"oauth_client\": [{ \"client_id\": " + jsonString(webClientId) + ", \"client_type\": 3 }],\n" +
                "    \"api_key\": [{ \"current_key\": \"\" }]\n" +
                "  }],\n" +
                "  \"configuration_version\": \"1\"\n" +
                "}\n";
    }

    private static String jsonString(String value) {
        StringBuilder escaped = new StringBuilder(value.length() + 2);
        escaped.append('"');
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            switch (character) {
                case '"': escaped.append("\\\""); break;
                case '\\': escaped.append("\\\\"); break;
                case '\b': escaped.append("\\b"); break;
                case '\f': escaped.append("\\f"); break;
                case '\n': escaped.append("\\n"); break;
                case '\r': escaped.append("\\r"); break;
                case '\t': escaped.append("\\t"); break;
                default:
                    if (character < 0x20) {
                        escaped.append(String.format("\\u%04x", (int) character));
                    } else {
                        escaped.append(character);
                    }
            }
        }
        escaped.append('"');
        return escaped.toString();
    }

    private static void validateGoogleServicesFile(File file) {
        if (file == null || !file.isFile()) {
            throw new GradleException("FATAL: Firebase configuration invalid: app/google-services.json is missing");
        }

        final String json;
        try {
            json = Files.readString(file.toPath(), StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new GradleException("FATAL: Could not read Firebase configuration file.", exception);
        }

        if (!containsJsonString(json, "project_id", PROJECT_ID)) {
            throw new GradleException("FATAL: Firebase configuration invalid: unexpected Firebase project_id");
        }
        if (!containsJsonString(json, "mobilesdk_app_id", MOBILE_SDK_APP_ID)) {
            throw new GradleException("FATAL: Firebase configuration invalid: expected Android Firebase app is missing");
        }
        if (!containsJsonString(json, "package_name", APPLICATION_ID)) {
            throw new GradleException("FATAL: Firebase configuration invalid: Android package does not match CAREflux applicationId");
        }

        Matcher keyMatch = Pattern.compile("\"current_key\"\\s*:\\s*\"([^\"]*)\"").matcher(json);
        if (!keyMatch.find() || keyMatch.group(1).trim().isEmpty()) {
            throw new GradleException("FATAL: Firebase configuration invalid: api_key.current_key is missing or empty; GOOGLE_API_KEY/FIREBASE_API_KEY was not supplied via .env, project properties, or environment");
        }
    }

    private static boolean containsJsonString(String json, String field, String expected) {
        String expression = "\"" + Pattern.quote(field) + "\"\\s*:\\s*\"" + Pattern.quote(expected) + "\"";
        return Pattern.compile(expression).matcher(json).find();
    }
}
