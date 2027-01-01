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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import de.kit.kastel.travart.kconfig.io.KconfigFormat;
import de.kit.kastel.travart.kconfig.io.KconfigModelDeserializer;
import de.kit.kastel.travart.kconfig.io.KconfigModelSerializer;
import de.kit.kastel.travart.kconfig.model.KconfigModel;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Checks that Kconfig syntax is read and written correctly.
 */
class KconfigSyntaxTest {

    private static final String OTHERS = """
			config X
				bool "X"

			config Y
				bool "Y"

			config Z
				bool "Z"
			""";

    private static KconfigModel read(String kconfig) throws Exception {
        return new KconfigModelDeserializer().deserialize(kconfig, KconfigFormat.getInstance());
    }

    /** Reads a symbol A with this line and writes the model again. */
    private static String readAndWrite(String line) throws Exception {
        return new KconfigModelSerializer().serialize(read(OTHERS + "\nconfig A\n\tbool \"A\"\n\t" + line + "\n"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "depends on X",
                "depends on !X",
                "depends on X && Y",
                "depends on X || Y",
                "depends on X && (Y || !Z)",
                "depends on (X && Y) || Z",
                "depends on !(X || Y)",
                "depends on n",
                "select X",
                "select X if Y",
                "select X if !Y",
                "select X if Y && Z"
            })
    void statementIsWrittenAsItWasRead(String line) throws Exception {
        String written = readAndWrite(line);
        assertTrue(written.contains("\t" + line + "\n"), written);
    }

    @ParameterizedTest
    @CsvSource({
        "depends on X&&Y, depends on X && Y",
        "depends on X=n, depends on !X",
        "depends on X!=n, depends on X",
        "depends on X && y, depends on X"
    })
    void statementIsSimplified(String line, String expected) throws Exception {
        String written = readAndWrite(line);
        assertTrue(written.contains("\t" + expected + "\n"), written);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "depends on X & Y",
                "depends on X | Y",
                "depends on ~X",
                "depends on X Y",
                "select X && Y",
                "depends on (X",
                "unknown X"
            })
    void invalidSyntaxIsReported(String line) {
        Exception exception = assertThrows(Exception.class, () -> readAndWrite(line));
        assertTrue(exception.getMessage().contains("line 12"), exception.getMessage());
    }

    @Test
    void unsupportedComparisonIsReported() {
        Exception exception = assertThrows(Exception.class, () -> readAndWrite("depends on X<Y"));
        assertTrue(exception.getMessage().contains("X<Y"), exception.getMessage());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "config A\n\tbool \"A\"\n\tdepends on X\n",
                "config A\n        bool \"A\"\n        depends on X\n",
                "config A\nbool \"A\"\ndepends on X\n",
                "config A\r\n\tbool \"A\"\r\n\tdepends on X\r\n",
                "config A\n\tbool \"A\"\n\tdepends on X",
                "# Comment\nconfig A # comment\n\tbool \"A\"\n# comment\n\t# comment\n\tdepends on X # comment\n",
                "config A\n\tbool \"A\"  \n\t\n\tdepends on \\\n\t\tX\t\n",
                "config A\n\tbool \"A\"\n\tdepends on X\n\thelp\n\t  It's a text.\n\n\t    config B\n\t  End.\n",
                "config A\n\tbool \"A\"\n\t---help---\n\t  Text\n\tdepends on X\n"
            })
    void layoutDoesNotMatter(String symbol) throws Exception {
        for (String kconfig : new String[] {symbol + "\n\n" + OTHERS, OTHERS + "\n" + symbol}) {
            KconfigModel model = read(kconfig);
            assertEquals(4, model.size(), kconfig);
            assertNotNull(model.getDependencies().get(model.get("A")), kconfig);
            assertEquals(
                    "X",
                    model.getDependencies()
                            .get(model.get("A"))
                            .iterator()
                            .next()
                            .getLeft()
                            .toString());
        }
    }

    @Test
    void menuNameIsQuoted() throws Exception {
        String written =
                new KconfigModelSerializer().serialize(read("menu \"Network options\"\n\n" + OTHERS + "\nendmenu\n"));
        assertTrue(written.startsWith("menu \"Network options\"\n"), written);
    }

    @ParameterizedTest
    @ValueSource(strings = {"bool", "tristate"})
    void typeCanFollowOtherLines(String type) throws Exception {
        String options = "\tdepends on X\n\tselect Y\n\t%s \"A\"\n".formatted(type);
        String written = new KconfigModelSerializer().serialize(read(OTHERS + "\nconfig A\n" + options));
        for (String line : options.split("\n")) {
            assertTrue(written.contains(line + "\n"), written);
        }
    }

    @Test
    void emptyMenuIsRead() throws Exception {
        KconfigModel model = read("menu \"M\"\n\nendmenu\n\nconfig A\n\tbool \"A\"\n");
        assertEquals(2, model.getNodes().size());
    }

    @Test
    void typeOfChoiceCanFollowOtherLines() throws Exception {
        KconfigModel model = read(OTHERS + """

				choice CH
					depends on X
					bool "CH"

					config A
						bool "A"

				endchoice
				""");
        String written = new KconfigModelSerializer().serialize(model);
        assertTrue(written.contains("choice CH\n\tbool \"CH\"\n\tdepends on X\n"), written);
        assertTrue(written.contains("config A\n"), written);
    }
}
