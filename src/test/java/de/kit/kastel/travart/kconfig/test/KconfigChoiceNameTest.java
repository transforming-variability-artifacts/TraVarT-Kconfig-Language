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
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import at.jku.cps.travart.core.common.IModelTransformer;
import at.jku.cps.travart.core.helpers.TraVarTUtils;
import at.jku.cps.travart.core.io.UVLDeserializer;
import at.jku.cps.travart.core.io.UVLSerializer;
import de.kit.kastel.travart.kconfig.io.KconfigFormat;
import de.kit.kastel.travart.kconfig.io.KconfigModelDeserializer;
import de.kit.kastel.travart.kconfig.io.KconfigModelSerializer;
import de.kit.kastel.travart.kconfig.model.KconfigModel;
import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigBooleanChoice;
import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigTristateChoice;
import de.kit.kastel.travart.kconfig.transformation.oneway.KconfigModelOneWayTransformer;
import de.kit.kastel.travart.kconfig.transformation.roundtrip.KconfigModelRoundtripTransformer;
import de.vill.model.FeatureModel;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Most choices in real Kconfig files have neither a name nor a type. Their
 * features get the prompt as name, as menus get their text.
 */
class KconfigChoiceNameTest {

    private static final Set<String> SYMBOLS = Set.of("A", "B", "C", "D", "X");
    private static final String X = "config X\n\tbool \"X\"\n\n";
    private static final String AB = "config A\n\tbool \"A\"\n\nconfig B\n\tbool \"B\"\n\n";
    private static final String CD = AB.replace('A', 'C').replace('B', 'D');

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

    private static Set<Set<String>> onlySymbols(Set<Set<String>> configurations) {
        return configurations.stream()
                .map(c -> c.stream().filter(SYMBOLS::contains).collect(Collectors.toSet()))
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

    private static String choice(String options, String content) {
        return "choice\n\t" + options.replace("\n", "\n\t") + "\n\n" + content + "endchoice\n\n";
    }

    private static Stream<String> files() {
        return Stream.of(
                choice("prompt \"Memory policy\"", AB),
                choice("prompt \"Memory policy\"\ndefault B", AB),
                choice("prompt \"Memory policy\"\noptional", AB),
                choice("prompt \"Memory policy\"\ndepends on X", AB),
                choice("prompt \"Memory policy\" if X", AB),
                choice("default B", AB),
                // The same text twice, and texts that are also the name of a symbol or of the root
                choice("prompt \"P\"", AB) + choice("prompt \"P\"\ndepends on X", CD),
                choice("prompt \"P\"", AB) + "menu \"P\"\n\tdepends on X\n\n" + CD + "endmenu\n",
                choice("prompt \"X\"", AB),
                choice("prompt \"C\"", AB) + CD,
                choice("prompt \"Kconfig-Root\"", AB),
                choice("prompt \"U\"", AB) + "config C\n\tbool \"C\"\n\tdepends on U || X\n",
                // Two menus with the same text but different conditions
                "menu \"M\"\n\tdepends on X\n\n" + AB + "endmenu\n\nmenu \"M\"\n\tdepends on !X\n\n" + CD + "endmenu\n",
                // Characters that UVL does not allow in names
                choice("prompt \"Linux 2.6 \\\"old\\\" (x86, arm)/etc\"", AB),
                "menu \"Linux 2.6 (old)\"\n\n" + AB + "endmenu\n",
                // Inside a menu, and with a block around the first symbol
                "menu \"M\"\n\tdepends on X\n\n" + choice("prompt \"P\"", AB) + "endmenu\n",
                choice("prompt \"P\"", "if X\n\nconfig C\n\tbool \"C\"\n\nendif\n\n" + AB));
    }

    @ParameterizedTest
    @MethodSource("files")
    void bothStrategiesKeepTheConfigurations(String file) throws Exception {
        String kconfig = X + file;
        Set<Set<String>> expected = KconfigConfigurations.of(kconfig);
        for (IModelTransformer<KconfigModel> strategy :
                List.of(new KconfigModelOneWayTransformer(), new KconfigModelRoundtripTransformer())) {
            FeatureModel model = toUvl(kconfig, strategy);
            assertEquals(expected, onlySymbols(UvlConfigurations.of(model)), () -> kconfig + "\n" + model);
            assertEquals(expected.size(), UvlConfigurations.of(model).size());
            String back = write(model, strategy);
            assertEquals(expected, onlySymbols(KconfigConfigurations.of(back)), () -> kconfig + "\n" + back);
            // Linux does not allow names and types of choices
            assertTrue(back.lines().map(String::strip).noneMatch(l -> l.startsWith("choice ")), back);
        }
    }

    @ParameterizedTest
    @MethodSource("files")
    void roundTripWritesTheSameFile(String file) throws Exception {
        var strategy = new KconfigModelRoundtripTransformer();
        // A choice without a prompt needs its type
        String expected = X + file.replace("choice\n\tdefault", "choice\n\tbool\n\tdefault");
        assertEquals(lines(expected), lines(write(toUvl(X + file, strategy), strategy)));
    }

    /** The names must not depend on the order in the file. */
    @ParameterizedTest
    @CsvSource({
        "Memory policy, Memory policy",
        "X, X_2",
        "Kconfig, Kconfig",
        "Kconfig-Root, Kconfig-Root_2",
        "Linux 2.6, Linux 2_6"
    })
    void featureHasThePromptAsName(String prompt, String name) throws Exception {
        FeatureModel model = toUvl(choice("prompt \"" + prompt + "\"", AB) + X, new KconfigModelRoundtripTransformer());
        assertEquals(
                name, TraVarTUtils.getFeature(model, "A").getParentFeature().getFeatureName());
        assertEquals(prompt, TraVarTUtils.getAttributeValue(TraVarTUtils.getFeature(model, name), "prompt"));
    }

    @Test
    void namesOfChoicesAreKept() throws Exception {
        String kconfig =
                X + "choice CH\n\tbool \"P\"\n\n" + AB + "endchoice\n\nconfig C\n\tbool \"C\"\n\tdepends on CH\n";
        var strategy = new KconfigModelRoundtripTransformer();
        assertEquals(lines(kconfig), lines(write(toUvl(kconfig, strategy), strategy)));
    }

    /** Without a name, C could not depend on the choice. */
    @Test
    void choiceInAConstraintGetsAName() throws Exception {
        String kconfig = write(
                new UVLDeserializer().deserialize("""
				features
					"Kconfig-Root"
						optional
							"Memory policy" {prompt 'Memory policy'}
								alternative
									A
									B
							C
				constraints
					C => "Memory policy"
				""", UVLSerializer.UVL_FORMAT),
                new KconfigModelRoundtripTransformer());
        assertTrue(kconfig.contains("choice Memory_policy\n\tbool \"Memory policy\"\n"), kconfig);
        assertTrue(kconfig.contains("depends on Memory_policy\n"), kconfig);
    }

    @Test
    void choiceHasTheTypeOfItsFirstSymbol() throws Exception {
        String mixed = choice("prompt \"P\"", AB.replaceFirst("bool", "tristate"));
        assertInstanceOf(KconfigTristateChoice.class, find(read(mixed), "P"));
        assertInstanceOf(KconfigBooleanChoice.class, find(read(choice("prompt \"P\"", AB)), "P"));
        assertInstanceOf(
                KconfigBooleanChoice.class,
                find(read(choice("prompt \"P\"", AB.replace("bool \"B\"", "tristate \"B\""))), "P"));
        // The order of the symbols can change, so the type is written if they are different
        var strategy = new KconfigModelRoundtripTransformer();
        assertTrue(lines(write(toUvl(mixed, strategy), strategy)).contains("tristate \"P\""));
    }

    private static Object find(KconfigModel model, String name) {
        return model.getNodes().stream()
                .filter(n -> n.getName().equals(name))
                .findFirst()
                .orElseThrow();
    }
}
