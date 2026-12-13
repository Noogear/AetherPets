package com.aether.pets.command;

import com.aether.command.annotation.Sub;
import com.aether.command.bridge.AetherCommandBridge;
import com.aether.config.core.ConfigManager;
import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.paper.MessageBundle;
import com.aether.config.yaml.YamlFormat;
import com.aether.pets.config.MainConfig;
import com.aether.pets.config.PluginConfig;
import com.aether.pets.pet.PetManagerImpl;
import com.aether.pets.runtime.AetherPetsRuntime;
import com.aether.text.SafeMiniMessage;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class CommandLocalizationTest {
    @Test
    void everySubcommandHasAKeyInBothBundledLanguages() throws Exception {
        ConfigManager cm = ConfigManager.builder().format(YamlFormat.create()).build();
        for (String lang : List.of("lang/en_US.yml", "lang/zh_CN.yml")) {
            com.aether.config.view.ConfigSection yaml;
            try (var input = new InputStreamReader(Objects.requireNonNull(getClass().getResourceAsStream("/" + lang)),
                    StandardCharsets.UTF_8)) {
                yaml = cm.parseSection(lang, input, new ConfigDiagnostics());
            }
            for (Class<?> type : List.of(AetherPetsCommand.class)) {
                for (var method : type.getDeclaredMethods()) {
                    Sub sub = method.getAnnotation(Sub.class);
                    if (sub != null) {
                        assertTrue(sub.desc().matches("command\\.desc\\.[a-z0-9-]+"), method::toString);
                        assertNotNull(yaml.getNonBlankString(sub.desc()), () -> lang + " is missing " + sub.desc());
                    }
                }
            }
        }
    }

    @Test
    void registeredHelpAndInvalidArgumentFollowPlayerLocale(@TempDir Path lang) throws Exception {
        var bundle = MessageBundle.builder(ConfigManager.builder().format(YamlFormat.create()).build(), lang)
                .defaults(path -> getClass().getClassLoader().getResourceAsStream(path),
                        "lang/en_US.yml", "lang/zh_CN.yml").load();
        var commands = com.aether.command.AetherCommands.builder(null)
                .messages(AetherCommandBridge.messages(bundle)).build();
        var runtime = mock(AetherPetsRuntime.class);
        var config = mock(PluginConfig.class);
        when(runtime.pluginConfig()).thenReturn(config);
        when(runtime.petManagerImpl()).thenReturn(mock(PetManagerImpl.class));
        when(runtime.messageService()).thenReturn(bundle);
        when(config.commands()).thenReturn(MainConfig.CommandSettings.DEFAULT);
        new AetherPetsCommand(runtime).registerInto(commands);
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        dispatcher.getRoot().addChild(commands.buildRootNode("root:aetherpets").orElseThrow());

        for (Locale locale : List.of(Locale.US, Locale.SIMPLIFIED_CHINESE)) {
            boolean zh = locale.equals(Locale.SIMPLIFIED_CHINESE);
            var player = mock(Player.class);
            when(player.locale()).thenReturn(locale);
            when(player.hasPermission(anyString())).thenReturn(true);
            var source = mock(CommandSourceStack.class);
            when(source.getSender()).thenReturn(player);

            assertEquals(1, dispatcher.execute("aetherpets help", source));
            var messages = ArgumentCaptor.forClass(Component.class);
            verify(player, atLeast(2)).sendMessage(messages.capture());
            var lines = messages.getAllValues().stream().map(SafeMiniMessage::plainText).toList();
            assertTrue(lines.getFirst().contains(zh ? "命令帮助" : "Help"), lines::toString);
            assertTrue(lines.stream().skip(1).anyMatch(line -> line.contains(zh ? "宠物" : "pet")), lines::toString);
            assertTrue(lines.stream().noneMatch(line -> line.contains("AetherPets") || line.contains("command.desc.")
                    || line.contains("<desc>") || line.contains("<root>")), lines::toString);

            for (String subcommand : List.of("info", "set")) {
                String error = assertThrows(CommandSyntaxException.class,
                        () -> dispatcher.execute("aetherpets " + subcommand + " missing", source)).getRawMessage().getString();
                assertTrue(error.contains(zh ? "未找到名为 missing 的宠物模板" : "Pet template not found: missing"), error);
                assertFalse(error.contains("AetherPets") || error.contains("<"), error);
            }
        }
    }
}
