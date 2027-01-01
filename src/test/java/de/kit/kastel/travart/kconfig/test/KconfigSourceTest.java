/*******************************************************************************
 * This Source Code Form is subject to the terms of the Mozilla
 * Public License, v. 2.0. If a copy of the MPL was not distributed
 * with this file, You can obtain one at
 * https://mozilla.org/MPL/2.0/.
 *
 * Contributors:
 * 	@author Kevin Feichtinger
 *
 * Copyright 2024 Karlsruhe Institute of Technology (KIT)
 * KASTEL - Dependability of Software-intensive Systems
 * All rights reserved
 *******************************************************************************/
package de.kit.kastel.travart.kconfig.test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import de.kit.kastel.travart.kconfig.io.KconfigFormat;
import de.kit.kastel.travart.kconfig.io.KconfigModelDeserializer;
import de.kit.kastel.travart.kconfig.io.KconfigModelSerializer;
import de.kit.kastel.travart.kconfig.model.KconfigModel;
import de.kit.kastel.travart.kconfig.transformation.roundtrip.KconfigModelRoundtripTransformer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Files that include other files with <code>source</code>. */
class KconfigSourceTest {

    private static final String B = "config B\n\tbool \"B\"\n\tdepends on A\n";

    @TempDir
    private Path folder;

    private static String symbol(String name) {
        return "config " + name + "\n\tbool \"" + name + "\"\n\n";
    }

    private Path write(String path, String content) throws Exception {
        Path file = folder.resolve(path);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, content);
    }

    private static KconfigModel read(Path file) throws Exception {
        return new KconfigModelDeserializer().deserializeFromFile(file);
    }

    private static String toText(KconfigModel model) throws Exception {
        return new KconfigModelSerializer().serialize(model);
    }

    /** The model is the same as if the content of the file was written instead of the line. */
    private static void assertSameAs(String expected, Path file) throws Exception {
        assertEquals(
                toText(new KconfigModelDeserializer().deserialize(expected, KconfigFormat.getInstance())),
                toText(read(file)));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "%s",
                "menu \"M\"\n\n%s\nendmenu\n",
                "if A\n\n%s\nendif\n",
                "choice\n\tprompt \"C\"\n\nconfig X\n\tbool \"X\"\n\n%s\nendchoice\n"
            })
    void statementsReplaceTheLine(String around) throws Exception {
        write("sub-folder/Kconfig", B);
        for (String line : new String[] {
            "source \"sub-folder/Kconfig\"\n",
            "source sub-folder/Kconfig\n",
            "\tsource 'sub-folder/Kconfig' # Comment\n"
        }) {
            assertSameAs(symbol("A") + around.formatted(B), write("Kconfig", symbol("A") + around.formatted(line)));
        }
    }

    /** The path starts at the top folder, for the main file and for the included ones. */
    @Test
    void pathStartsAtTheTopFolder() throws Exception {
        write("init/Kconfig", symbol("C") + "source \"init/Kconfig.debug\"\n");
        write("init/Kconfig.debug", symbol("D"));
        write("arch/x/Kconfig.debug", symbol("E"));
        assertSameAs(
                symbol("A") + symbol("C") + symbol("D") + symbol("E"),
                write("arch/x/Kconfig", symbol("A") + "source \"init/Kconfig\"\nsource \"arch/x/Kconfig.debug\"\n"));
    }

    /** A single file with the same path can also be in another folder. */
    @Test
    void folderWithMostFilesIsUsed() throws Exception {
        write("crypto/Kconfig", symbol("C"));
        write("init/Kconfig", symbol("D"));
        write("arch/x/crypto/Kconfig", symbol("E"));
        assertSameAs(
                symbol("C") + symbol("D"),
                write("arch/x/Kconfig", "source \"crypto/Kconfig\"\nsource \"init/Kconfig\"\n"));
    }

    @Test
    void emptyFilesAreAllowed() throws Exception {
        write("empty", "");
        write("comment", "# Nothing\n");
        assertSameAs(symbol("A"), write("Kconfig", "source \"empty\"\n" + symbol("A") + "source \"comment\"\n"));
        assertEquals("", toText(read(write("Kconfig", "source \"empty\"\n"))));
    }

    @Test
    void missingFileIsAnError() throws Exception {
        Path file = write("Kconfig", symbol("A") + "source \"sub/Kconfig\"\n");
        String message = assertThrows(Exception.class, () -> read(file)).getMessage();
        assertTrue(message.contains("sub/Kconfig") && message.contains("line 4"), message);
        assertThrows(NoSuchFileException.class, () -> read(folder.resolve("other.Kconfig")));
    }

    /** For example in the online tool. The symbols of the file are not defined then. */
    @Test
    void textWithoutAFolderLeavesTheFileOut() throws Exception {
        String kconfig = "config A\n\tbool \"A\"\n\tdepends on FOO || X\n\n" + symbol("X");
        assertEquals(
                toText(new KconfigModelDeserializer().deserialize(kconfig, KconfigFormat.getInstance())),
                toText(new KconfigModelDeserializer()
                        .deserialize("source \"sub/Kconfig\"\n" + kconfig, KconfigFormat.getInstance())));
    }

    @Test
    void fileThatIncludesItselfIsAnError() throws Exception {
        write("sub/Kconfig", symbol("B") + "source \"Kconfig\"\n");
        Path file = write("Kconfig", "source \"sub/Kconfig\"\n");
        String message = assertThrows(Exception.class, () -> read(file)).getMessage();
        assertTrue(message.contains("includes itself"), message);
    }

    @Test
    void syntaxErrorShowsTheIncludedFile() throws Exception {
        write("sub/Kconfig", symbol("B") + "config C\n\tbool & \"C\"\n");
        Path file = write("Kconfig", "source \"sub/Kconfig\"\n");
        String message = assertThrows(Exception.class, () -> read(file)).getMessage();
        assertTrue(message.contains("sub/Kconfig line 5"), message);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Kconfig", "Kconfig.debug", "Config.in", "car.Kconfig"})
    void usualFileNames(String name) throws Exception {
        assertSameAs(symbol("A"), write(name, symbol("A")));
    }

    @Test
    void otherFileNameIsAnError() throws Exception {
        Path file = write("car.uvl", symbol("A"));
        assertThrows(Exception.class, () -> read(file));
    }

    @Test
    void oldFilesAreNotUtf8() throws Exception {
        Path file = Files.write(
                folder.resolve("Kconfig"),
                "config A\n\tbool \"Gr\u00f6\u00dfe\"\n".getBytes(StandardCharsets.ISO_8859_1));
        assertTrue(toText(read(file)).contains("Gr\u00f6\u00dfe"));
    }

    /** The way back writes one file with everything. */
    @Test
    void roundTripWritesOneFile() throws Exception {
        write("sub/Kconfig", B);
        Path file = write("Kconfig", symbol("A") + "source \"sub/Kconfig\"\n");
        var strategy = new KconfigModelRoundtripTransformer();
        assertEquals(toText(read(file)), toText(strategy.transform(strategy.transform(read(file)))));
    }
}
