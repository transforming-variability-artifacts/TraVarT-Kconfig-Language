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
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Symbols with more than one definition. They become one symbol. */
class KconfigDefinitionTest {

    private static final String SYMBOLS =
            "config B\n\tbool \"B\"\n\nconfig C\n\tbool \"C\"\n\nconfig D\n\tbool \"D\"\n\n";

    private static KconfigModel read(String kconfig) throws Exception {
        return new KconfigModelDeserializer().deserialize(kconfig, KconfigFormat.getInstance());
    }

    /** The words of all lines, sorted. The order of the definitions has no meaning. */
    private static List<String> lines(KconfigModel model) throws Exception {
        return new KconfigModelSerializer()
                .serialize(model)
                .lines()
                .map(String::strip)
                .filter(l -> !l.isEmpty())
                .sorted()
                .toList();
    }

    /** Also checks the way back. */
    private static void assertMerged(String expected, String kconfig) throws Exception {
        assertEquals(lines(read(SYMBOLS + expected)), lines(read(SYMBOLS + kconfig)));
        var strategy = new KconfigModelRoundtripTransformer();
        assertEquals(
                lines(read(SYMBOLS + expected)),
                lines(strategy.transform(strategy.transform(read(SYMBOLS + kconfig)))));
    }

    @Test
    void everythingOnlyCountsWithItsOwnCondition() throws Exception {
        assertMerged("""
				config A
					bool "A" if B
					default y if D && C
					default n if C
					select D if B
					depends on B || C
				""", """
				config A
					bool "A"
					select D
					depends on B

				config A
					bool
					default y if D
					default n
					depends on C
				""");
    }

    @Test
    void promptOfAllDefinitionsNeedsNoCondition() throws Exception {
        assertMerged(
                "config A\n\tbool \"A\"\n\tdepends on B || (C && D)\n",
                "config A\n\tbool \"A\"\n\tdepends on B\n\nconfig A\n\tbool \"A\"\n\tdepends on C\n\tdepends on D\n");
    }

    @Test
    void sameConditionIsWrittenOnce() throws Exception {
        assertMerged(
                "config A\n\tbool \"A\"\n\tdefault y\n\tdepends on B\n",
                "config A\n\tbool \"A\"\n\tdepends on B\n\nconfig A\n\tdefault y\n\tdepends on B\n");
    }

    @Test
    void oneDefinitionWithoutCondition() throws Exception {
        assertMerged(
                "config A\n\tbool \"A\"\n\tdefault y if B\n",
                "config A\n\tbool\n\tdefault y\n\tdepends on B\n\nconfig A\n\tbool \"A\"\n");
    }

    /** Otherwise, the unused names could create a dependency loop. */
    @Test
    void definitionThatNeverApplies() throws Exception {
        assertMerged(
                "config A\n\tbool \"A\"\n\tdefault y if n\n\tdepends on B\n",
                "config A\n\tbool \"A\"\n\tdepends on B\n\nconfig A\n\tdefault y if C\n\tdepends on D && C\n\tdepends on n\n");
    }

    @Test
    void numbersAndTexts() throws Exception {
        assertMerged("""
				config N
					int "N" if B
					range 1 5 if B
					range 2 9 if D && C
					default 3 if B
					default 4 if C
					depends on B || C

				config S
					string "S"
					default "a \\"b\\"" if B
					default "c" if !B
				""", """
				config N
					int "N"
					range 1 5
					default 3
					depends on B

				config N
					int
					range 2 9 if D
					default 4
					depends on C

				if B

				config S
					default "a \\"b\\""

				endif

				config S
					string "S"
					default "c" if !B
				""");
    }

    @Test
    void differentPrompts() throws Exception {
        assertMerged(
                "config A\n\tbool \"First\"\n\tdepends on B || C\n",
                "config A\n\tbool \"First\"\n\tdepends on B\n\nconfig A\n\tbool \"Second\"\n\tdepends on C\n");
    }

    /** It stays in the menus and blocks that contain all definitions. */
    @Test
    void differentMenus() throws Exception {
        assertMerged("""
				menu "M"
					depends on B

				menu "M1"
					depends on C

				endmenu

				menu "M2"

				endmenu

				config A
					bool "A" if C
					default y if D
					depends on C || D

				endmenu
				""", """
				menu "M"
					depends on B

				menu "M1"
					depends on C

				config A
					bool "A"

				endmenu

				menu "M2"

				if D

				config A
					bool
					default y

				endif

				endmenu

				endmenu
				""");
    }

    @Test
    void sameMenuAndBlock() throws Exception {
        assertMerged(
                "menu \"M\"\n\tdepends on B\n\nif C\n\nconfig A\n\tbool \"A\"\n\tdefault y\n\nendif\n\nendmenu\n",
                "menu \"M\"\n\tdepends on B\n\nif C\n\nconfig A\n\tbool \"A\"\n\nconfig A\n\tdefault y\n\nendif\n\nendmenu\n");
    }

    /** Kconfig shows the symbol below X, so it is not a part of the choice. An example is USB_OTG in Linux. */
    @Test
    void symbolBelowAnotherOneInAChoice() throws Exception {
        String choice =
                "choice\n\tprompt \"CH\"\n\nconfig X\n\tbool \"X\"\n\n%sconfig Y\n\tbool \"Y\"\n\nendchoice\n\n";
        assertMerged(
                choice.formatted("") + "config A\n\tbool \"A\" if X\n\tdefault y if B\n\tdepends on X || B\n",
                choice.formatted("config A\n\tbool \"A\"\n\tdepends on X\n\n")
                        + "config A\n\tbool\n\tdefault y\n\tdepends on B\n");
    }

    private static Stream<Arguments> symbolsOfAChoice() {
        return Stream.of(
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nchoice\n\tprompt \"Choice\"\n\nconfig B\n\tbool \"B\"\n\nconfig C\n\tbool \"C\"\n\nendchoice\n\nconfig B\n\tbool\n\tdefault y",
                        "nnny nnyn nyny nyyn ymny ymyn ynny ynyn yyny yyyn"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nchoice\n\tprompt \"Choice\"\n\nconfig B\n\tbool \"B\"\n\tdepends on A\n\nconfig C\n\tbool \"C\"\n\nendchoice\n\nconfig B\n\tbool\n\tdepends on MODULES",
                        "nnny nyny nyyn ymny ymyn ynny yyny yyyn"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nchoice\n\tprompt \"Choice\"\n\nconfig B\n\tbool \"B\" if A\n\nconfig C\n\tbool \"C\"\n\nif !A\n\nconfig B\n\tbool \"B\"\n\nendif\n\nendchoice",
                        "nnny nnyn nyny nyyn ymny ymyn ynny ynyn yyny yyyn"),
                Arguments.of(
                        "choice\n\tprompt \"Choice\"\n\nconfig B\n\tbool \"B\"\n\nconfig C\n\tbool \"C\"\n\nendchoice\n\nconfig A\n\tbool\n\nif MODULES\n\nconfig B\n\tbool\n\tselect A\n\nendif",
                        "nnny nnyn ynny yyyn"),
                Arguments.of(
                        "config B\n\tbool\n\tdefault y\n\nif MODULES\n\nchoice\n\tprompt \"Choice\"\n\nconfig B\n\tbool \"B\"\n\nconfig C\n\tbool \"C\"\n\nendchoice\n\nendif",
                        "nnn yny yyn"));
    }

    /** The configurations were created with kconfiglib, see {@link KconfigModuleTest}. An example is H83007 in Linux. */
    @ParameterizedTest
    @MethodSource("symbolsOfAChoice")
    void symbolOfAChoice(String file, String expected) throws Exception {
        KconfigModuleTest.assertConfigurations(expected, file);
    }

    @Test
    void mergedSymbolStaysInTheChoice() throws Exception {
        String choice =
                "choice\n\tprompt \"CH\"\n\nconfig A\n\tbool \"A\"\n%s\nconfig X\n\tbool \"X\"\n\nendchoice\n\nconfig B\n\tbool \"B\"\n\n";
        assertMerged(
                choice.formatted("\tdefault y if B\n"),
                choice.formatted("") + "config A\n\tbool\n\tdefault y\n\tdepends on B\n");
        // A second prompt outside is an error in the file
        assertMerged(choice.formatted(""), choice.formatted("") + "if B\n\nconfig A\n\tbool \"Other\"\n\nendif\n");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "choice\n\tprompt \"1\"\n\nconfig A\n\tbool \"A\"\n\nendchoice\n\nchoice\n\tprompt \"2\"\n\nconfig A\n\tbool \"A\"\n\nendchoice\n",
                "choice A\n\tbool \"A\"\n\nconfig X\n\tbool \"X\"\n\nendchoice\n\nchoice A\n\tbool \"A\"\n\nconfig Y\n\tbool \"Y\"\n\nendchoice\n",
                "config A\n\tbool \"A\"\n\nconfig A\n\tint \"A\"\n"
            })
    void unsupportedDefinitionsAreAnError(String kconfig) {
        String message =
                assertThrows(IllegalStateException.class, () -> read(kconfig)).getMessage();
        assertTrue(message.startsWith("A is defined"), message);
    }
}
