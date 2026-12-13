package com.aether.pets;

import com.aether.config.core.ConfigManager;
import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.paper.MessageBundle;
import com.aether.config.view.ConfigSection;
import com.aether.gui.menu.MenuParser;
import com.aether.action.ReactionSpec;
import com.aether.gui.menu.MenuRegistry;
import com.aether.gui.menu.MenuSpec;
import com.aether.pets.config.PluginConfig;
import com.aether.pets.gui.PetMenuGui;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

class DeclarativePetMenuTest {

    private static final Pattern LANG_TOKEN = Pattern.compile("[<{]lang:([^}>]+)[}>]", Pattern.CASE_INSENSITIVE);

    @Test
    void petsMenuValidatesZeroWarningsAndAllLangKeysExistInBothLocales(@TempDir Path tempDir) throws Exception {
        ConfigManager cm = PluginConfig.createConfigManager();
        String yaml;
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("menus/pets.yml")) {
            assertNotNull(in, "Missing bundled menus/pets.yml");
            yaml = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        ConfigDiagnostics diag = new ConfigDiagnostics();
        ConfigSection sec = cm.parseSection("pets.yml", new StringReader(yaml), diag);
        assertFalse(diag.hasErrors(), () -> "pets.yml parse errors: " + diag.formatAll());

        MenuSpec spec = MenuParser.parse("pets", sec);
        assertEquals("pets:unlocked", spec.icon('.').source());
        assertEquals('X', spec.icon('.').emptyIcon());

        MenuRegistry reg = new MenuRegistry();
        PetMenuGui.registerMenuActions(null, reg);
        List<String> warnings = reg.validateMenuSpec(spec, Set.of("pets"));
        assertTrue(warnings.isEmpty(), () -> "Menu validation warnings: " + warnings);

        MessageBundle bundle = MessageBundle.loadDefault(
            cm, tempDir,
            p -> getClass().getClassLoader().getResourceAsStream(p.startsWith("/") ? p.substring(1) : p),
            "zh_CN",
            "lang/zh_CN.yml",
            "lang/en_US.yml"
        );
        List<String> textsToScan = new java.util.ArrayList<>(spec.titles());
        spec.icons().values().forEach(icon -> collectTexts(icon, textsToScan));
        int checked = 0;
        for (String text : textsToScan) {
            Matcher m = LANG_TOKEN.matcher(text);
            while (m.find()) {
                String key = m.group(1).trim();
                assertTrue(bundle.hasKey(Locale.SIMPLIFIED_CHINESE, key), "Missing zh_CN lang key: " + key);
                assertTrue(bundle.hasKey(Locale.US, key), "Missing en_US lang key: " + key);
                checked++;
            }
        }
        assertTrue(checked >= 10, "Expected at least 10 <lang:...> keys in menus/pets.yml");
    }

    private static void collectTexts(com.aether.gui.menu.MenuIconSpec icon, List<String> out) {
        if (icon.display() != null) {
            if (icon.display().name() != null) out.add(icon.display().name());
            out.addAll(icon.display().lore());
        }
        icon.actions().values().forEach(reactions -> collectActions(reactions, out));
        icon.subIcons().forEach(sub -> collectTexts(sub, out));
    }

    private static void collectActions(List<ReactionSpec> reactions, List<String> out) {
        for (ReactionSpec reaction : reactions) {
            switch (reaction) {
                case ReactionSpec.ActionLine line -> out.add(line.raw());
                case ReactionSpec.Targeted target -> collectActions(target.actions(), out);
                case ReactionSpec.WeightedRandom random ->
                        random.entries().forEach(entry -> collectActions(entry.actions(), out));
                case ReactionSpec.Conditional branch -> {
                    collectActions(branch.actions(), out);
                    collectActions(branch.deny(), out);
                }
            }
        }
    }
}
