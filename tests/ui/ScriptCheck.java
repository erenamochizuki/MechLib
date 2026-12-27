import org.json.JSONObject;
import org.moci.mechlib.tests.ui.UiFixture;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarFile;

/** Host side only. The class path includes engine JARs and the fixture, never mod classes. */
public final class ScriptCheck {
    private static ClassLoader scripts(ClassLoader engine) throws Exception {
        // A headless JVM has no initialized game settings. Supply devMode=false only in this process.
        JSONObject defaults = new JSONObject().put("devMode", false);
        for (var field : Class.forName("com.fs.starfarer.settings.StarfarerSettings").getDeclaredFields()) {
            if (field.getType() != JSONObject.class || !Modifier.isStatic(field.getModifiers())) continue;
            field.setAccessible(true);
            if (field.get(null) == null) field.set(null, defaults);
        }
        Class<?> type;
        try {
            type = Class.forName("com.fs.starfarer.loading.scripts.ScriptClassLoader"); // 0.98.5a
        } catch (ClassNotFoundException olderGame) {
            type = Class.forName("com.fs.starfarer.loading.scripts.B"); // 0.98a
        }
        var loader = (ClassLoader) type.getConstructor(ClassLoader.class).newInstance(engine);
        try {
            loader.loadClass("java.lang.reflect.Proxy");
            throw new AssertionError("Script restrictions are inactive");
        } catch (SecurityException expected) {
            return loader;
        }
    }

    private static void origin(ClassLoader mods, String name, String jar) throws Exception {
        Class<?> type = Class.forName(name, true, mods);
        Path source = Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI());
        if (!Files.isSameFile(source, Path.of(jar))) throw new AssertionError(name + " loaded from " + source);
        type.getDeclaredMethods();
    }

    private static void widgets(ClassLoader mods, String jar, String folder) throws Exception {
        try (JarFile file = new JarFile(jar)) {
            var entries = file.stream().map(e -> e.getName())
                    .filter(n -> n.startsWith(folder) && n.endsWith(".class")).toList();
            if (entries.isEmpty()) throw new AssertionError("Missing UI classes in " + folder);
            for (String entry : entries) {
                origin(mods, entry.substring(0, entry.length() - 6).replace('/', '.'), jar);
            }
            System.out.println("Loaded " + entries.size() + " classes from " + folder);
        }
    }

    public static void main(String[] args) throws Throwable {
        String scenario = args[1];
        boolean moci = scenario.equals("moci");
        var engine = ScriptCheck.class.getClassLoader();
        var parent = args[0].equals("script") ? scripts(engine) : engine;
        UiFixture fixture = new UiFixture(args[2]);
        URL[] urls = new URL[args.length - 3];
        for (int i = 0; i < urls.length; i++) urls[i] = Path.of(args[i + 3]).toUri().toURL();
        try (var mods = new URLClassLoader(urls, parent)) {
            String host = "data.campaign.intel.Moci_CombatSquadManagerIntel";
            String provider = "data.campaign.intel.Moci_ShipboardAIManagerIntel";
            origin(mods, host, args[4]);
            origin(mods, "org.moci.mechlib.api.ManagementPageProvider", args[4]);
            widgets(mods, args[4], "data/campaign/fighter/ui/");
            if (moci) {
                origin(mods, provider, args[5]);
                widgets(mods, args[5], "data/campaign/intel/ui/");
            } else if (mods.getResource(provider.replace('.', '/') + ".class") != null) {
                throw new AssertionError("Moci leaked into standalone scenario");
            }
            String test = "data.campaign.fighter." + (moci ? "MociUiTest" : "ManagementUiTest");
            Class.forName(test, true, mods).getMethod("run", UiFixture.class, String.class).invoke(null, fixture, scenario);
            System.out.println("PASS " + scenario + " (" + args[0] + "): " + fixture.checks + " checks");
        } catch (InvocationTargetException ex) {
            throw ex.getCause();
        }
    }
}
