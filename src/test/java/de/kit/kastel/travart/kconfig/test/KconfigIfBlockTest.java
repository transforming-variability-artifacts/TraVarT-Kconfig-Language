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
import static org.junit.jupiter.api.Assertions.assertFalse;

import at.jku.cps.travart.core.common.IModelTransformer;
import at.jku.cps.travart.core.io.UVLDeserializer;
import at.jku.cps.travart.core.io.UVLSerializer;
import de.kit.kastel.travart.kconfig.io.KconfigFormat;
import de.kit.kastel.travart.kconfig.io.KconfigModelDeserializer;
import de.kit.kastel.travart.kconfig.io.KconfigModelSerializer;
import de.kit.kastel.travart.kconfig.model.KconfigModel;
import de.kit.kastel.travart.kconfig.model.nodes.menu.KconfigMenuNode;
import de.kit.kastel.travart.kconfig.transformation.oneway.KconfigModelOneWayTransformer;
import de.kit.kastel.travart.kconfig.transformation.roundtrip.KconfigModelRoundtripTransformer;
import de.vill.model.FeatureModel;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * An <code>if</code> block means the same as <code>depends on</code> for every
 * element in it. The round trip writes the blocks again.
 */
class KconfigIfBlockTest {

    private static final String SYMBOLS = """
			config X
				bool "X"

			config Y
				bool "Y"

			""";

    private static final String CHOICE = """
			choice CH
				bool "CH"

			config C1
				bool "C1"

			config C2
				bool "C2"

			endchoice

			""";

    private static KconfigModel read(String kconfig) throws Exception {
        return new KconfigModelDeserializer().deserialize(kconfig, KconfigFormat.getInstance());
    }

    private static String write(FeatureModel model, IModelTransformer<KconfigModel> strategy) throws Exception {
        return new KconfigModelSerializer().serialize(strategy.transform(model));
    }

    /** Also writes the feature model to text and reads it again. */
    private static FeatureModel toUvl(String kconfig, IModelTransformer<KconfigModel> strategy) throws Exception {
        FeatureModel model = strategy.transform(read(kconfig));
        return new UVLDeserializer().deserialize(new UVLSerializer().serialize(model), UVLSerializer.UVL_FORMAT);
    }

    private static Set<Set<String>> configurationsOf(FeatureModel model, Set<String> symbols) {
        return UvlConfigurations.of(model).stream()
                .map(c -> c.stream().filter(symbols::contains).collect(Collectors.toSet()))
                .collect(Collectors.toSet());
    }

    /** The words of all lines, sorted. The order of the definitions has no meaning. */
    private static List<String> lines(String kconfig) {
        return kconfig.lines()
                .map(String::strip)
                .filter(l -> !l.isEmpty())
                .sorted()
                .toList();
    }

    private static Stream<String> blocks() {
        String a = "config A\n\tbool \"A\"\n\n";
        return Stream.of(
                "if X\n\n" + a + "endif\n",
                // Nested, and with own conditions
                "if X\n\n" + a + "if !Y\n\nconfig B\n\tbool \"B\"\n\tdepends on A\n\nendif\n\nendif\n",
                // Conditions with several symbols
                "if X || Y\n\n" + a + "endif\n\nif X && !Y\n\nconfig B\n\tbool \"B\"\n\nendif\n",
                // Symbols without a prompt, default values, select and conditions of prompts
                "if X\n\nconfig A\n\tbool\n\tdefault y if Y\n\nconfig B\n\tbool \"B\" if Y\n\n"
                        + "config C\n\tbool \"C\"\n\tselect D\n\nconfig D\n\tbool\n\nendif\n",
                // Around menus and choices, and inside a menu
                "if X\n\n" + CHOICE + "endif\n",
                "if X\n\nif Y\n\n" + CHOICE + "endif\n\nendif\n",
                "if X\n\nmenu \"M\"\n\n" + a + "endmenu\n\nendif\n",
                "menu \"M\"\n\nif X\n\n" + a + "if Y\n\n" + CHOICE + "endif\n\nendif\n\nendmenu\n",
                "if X\n\nmenu \"M\"\n\nif Y\n\n" + a + "endif\n\nendmenu\n\nendif\n",
                // Inside a choice
                CHOICE.replace("config C2", "if X\n\nconfig C2").replace("endchoice", "endif\n\nendchoice"),
                "if Y\n\n" + CHOICE.replace("config C2", "if X\n\nconfig C2").replace("endchoice", "endif\n\nendchoice")
                        + "endif\n",
                // The same condition twice
                "if X\n\nconfig A\n\tbool \"A\"\n\tdepends on X\n\nendif\n");
    }

    @ParameterizedTest
    @MethodSource("blocks")
    void bothStrategiesKeepTheConfigurations(String block) throws Exception {
        String kconfig = SYMBOLS + block;
        Set<Set<String>> expected = KconfigConfigurations.of(kconfig);
        Set<String> symbols = read(kconfig).getNodes().stream()
                .filter(n -> !(n instanceof KconfigMenuNode))
                .map(n -> n.getName())
                .collect(Collectors.toSet());
        for (IModelTransformer<KconfigModel> strategy :
                List.of(new KconfigModelOneWayTransformer(), new KconfigModelRoundtripTransformer())) {
            FeatureModel model = toUvl(kconfig, strategy);
            assertEquals(expected, configurationsOf(model, symbols), () -> kconfig + "\n" + model);
            assertEquals(expected.size(), UvlConfigurations.of(model).size());
            String back = write(model, strategy);
            assertEquals(
                    expected,
                    KconfigConfigurations.of(back).stream()
                            .map(c -> c.stream().filter(symbols::contains).collect(Collectors.toSet()))
                            .collect(Collectors.toSet()),
                    () -> kconfig + "\n" + back);
        }
    }

    @ParameterizedTest
    @MethodSource("blocks")
    void roundTripWritesTheBlocksAgain(String block) throws Exception {
        String kconfig = SYMBOLS + block;
        var strategy = new KconfigModelRoundtripTransformer();
        assertEquals(lines(kconfig), lines(write(toUvl(kconfig, strategy), strategy)));
    }

    @Test
    void oneWayWritesDependsOn() throws Exception {
        String kconfig = SYMBOLS + "if X\n\nconfig A\n\tbool \"A\"\n\nendif\n";
        var strategy = new KconfigModelOneWayTransformer();
        FeatureModel model = toUvl(kconfig, strategy);
        assertFalse(model.toString().contains("ifBlock"));
        assertFalse(lines(write(model, strategy)).contains("if X"));
    }

    /** Then the block would be wrong, and all other conditions are written with "depends on". */
    @Test
    void changedFeatureModelIsWrittenWithoutTheBlock() throws Exception {
        String kconfig = SYMBOLS + "if X && Y\n\nconfig A\n\tbool \"A\"\n\nendif\n";
        var strategy = new KconfigModelRoundtripTransformer();
        FeatureModel model = toUvl(kconfig, strategy);
        model.getOwnConstraints().clear();
        assertEquals(lines(SYMBOLS + "config A\n\tbool \"A\"\n"), lines(write(model, strategy)));
    }

    /** A symbol that depends on the one before it is not part of the choice, also if the condition is a block. */
    @ParameterizedTest
    @ValueSource(strings = {"", "if X\n\n"})
    void blockWithAnotherSymbolOfTheChoice(String around) throws Exception {
        String kconfig = SYMBOLS
                + around
                + CHOICE.replace("config C2", "if C1\n\nconfig C1A\n\tbool \"C1A\"\n\nendif\n\nconfig C2")
                + (around.isEmpty() ? "" : "endif\n");
        Set<Set<String>> expected = KconfigConfigurations.of(kconfig);
        Set<String> symbols = Set.of("X", "Y", "C1", "C1A", "C2");
        for (IModelTransformer<KconfigModel> strategy :
                List.of(new KconfigModelOneWayTransformer(), new KconfigModelRoundtripTransformer())) {
            FeatureModel model = toUvl(kconfig, strategy);
            assertEquals(expected, configurationsOf(model, symbols));
            assertEquals(
                    expected,
                    KconfigConfigurations.of(write(model, strategy)).stream()
                            .map(c -> c.stream().filter(symbols::contains).collect(Collectors.toSet()))
                            .collect(Collectors.toSet()));
        }
    }

    @Test
    void emptyBlock() throws Exception {
        assertEquals(2, read(SYMBOLS + "if X\n\nendif\n").getNodes().size());
    }

    /** Checks the text, because the number of blocks matters here. */
    @Test
    void elementsOfOneBlockStayTogether() throws Exception {
        String kconfig = SYMBOLS
                + "if X\n\nconfig A\n\tbool \"A\"\n\nconfig B\n\tbool \"B\"\n\nmenu \"M\"\n\nendmenu\n\nendif\n";
        var strategy = new KconfigModelRoundtripTransformer();
        String back = write(toUvl(kconfig, strategy), strategy);
        assertEquals(1, back.lines().filter("if X"::equals).count(), back);
        assertEquals(
                toUvl(kconfig, strategy).getFeatureMap().keySet(),
                toUvl(back, strategy).getFeatureMap().keySet());
    }
}
