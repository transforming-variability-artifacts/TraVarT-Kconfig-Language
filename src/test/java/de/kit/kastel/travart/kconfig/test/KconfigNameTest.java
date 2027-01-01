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

import at.jku.cps.travart.core.common.IModelTransformer;
import at.jku.cps.travart.core.io.UVLDeserializer;
import at.jku.cps.travart.core.io.UVLSerializer;
import de.kit.kastel.travart.kconfig.io.KconfigFormat;
import de.kit.kastel.travart.kconfig.io.KconfigModelDeserializer;
import de.kit.kastel.travart.kconfig.io.KconfigModelSerializer;
import de.kit.kastel.travart.kconfig.model.KconfigModel;
import de.kit.kastel.travart.kconfig.transformation.oneway.KconfigModelOneWayTransformer;
import de.kit.kastel.travart.kconfig.transformation.roundtrip.KconfigModelRoundtripTransformer;
import de.vill.model.FeatureModel;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * UVL names that are not valid in Kconfig are changed. The prompt shows the
 * original name.
 */
class KconfigNameTest {

    private static final String OPTIONAL = """
			features
				Root
					optional
						"LHS/RHS"
						"In-place"
						select
						C
			""";

    /** The names in the Kconfig file and in the UVL model. */
    private static final Map<String, String> NAMES =
            Map.of("LHS_RHS", "LHS/RHS", "In_place", "In-place", "select_", "select");

    private static FeatureModel read(String uvl) throws Exception {
        return new UVLDeserializer().deserialize(uvl, UVLSerializer.UVL_FORMAT);
    }

    private static String write(FeatureModel model, IModelTransformer<KconfigModel> strategy) throws Exception {
        return new KconfigModelSerializer().serialize(strategy.transform(model));
    }

    private static String toKconfig(String features) throws Exception {
        return write(read("features\n\tRoot\n\t\toptional\n" + features), new KconfigModelOneWayTransformer());
    }

    private static List<String> symbols(String kconfig) {
        return kconfig.lines()
                .map(String::strip)
                .filter(l -> l.startsWith("config "))
                .map(l -> l.substring(7))
                .sorted()
                .toList();
    }

    /** Constraints are written as depends on, default values and conditions of prompts. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "\"LHS/RHS\" => \"In-place\"",
                "\"LHS/RHS\" | \"In-place\"",
                "\"LHS/RHS\" | C",
                "C | select",
                "!select | !\"In-place\"",
                "\"LHS/RHS\" <=> select",
                "C <=> \"In-place\" & select",
                "\"LHS/RHS\" & select => \"In-place\"",
                "!\"In-place\"",
                "select"
            })
    void allConditionsUseTheNewNames(String constraint) throws Exception {
        FeatureModel model = read(OPTIONAL + "constraints\n\t" + constraint + "\n");
        String kconfig = write(model, new KconfigModelOneWayTransformer());
        assertEquals(
                UvlConfigurations.of(model),
                KconfigConfigurations.of(kconfig).stream()
                        .map(c -> c.stream().map(n -> NAMES.getOrDefault(n, n)).collect(Collectors.toSet()))
                        .collect(Collectors.toSet()),
                kconfig);
        new KconfigModelDeserializer().deserialize(kconfig, KconfigFormat.getInstance());
    }

    @Test
    void promptShowsTheOriginalName() throws Exception {
        String kconfig = toKconfig("\t\t\t\"LHS/RHS\"\n\t\t\tselect\n\t\t\t\"A-B\" {prompt 'Text'}\n");
        assertTrue(kconfig.contains("config LHS_RHS\n\tbool \"LHS/RHS\"\n"), kconfig);
        assertTrue(kconfig.contains("config select_\n\tbool \"select\"\n"), kconfig);
        assertTrue(kconfig.contains("config A_B\n\tbool \"Text\"\n"), kconfig);
    }

    /** A valid name is never changed, and the numbers do not depend on the order in the file. */
    @Test
    void equalNamesGetANumber() throws Exception {
        List<String> expected = List.of("A_B", "A_B_2", "A_B_3", "Root");
        assertEquals(expected, symbols(toKconfig("\t\t\t\"A-B\"\n\t\t\t\"A/B\"\n\t\t\tA_B\n")));
        String kconfig = toKconfig("\t\t\tA_B\n\t\t\t\"A/B\"\n\t\t\t\"A-B\"\n");
        assertEquals(expected, symbols(kconfig));
        assertTrue(kconfig.contains("config A_B_2\n\tbool \"A-B\"\n"), kconfig);
        assertEquals(List.of("Root", "if_", "if_2"), symbols(toKconfig("\t\t\tif\n\t\t\tif_\n")));
    }

    @Test
    void choice() throws Exception {
        FeatureModel model = read("features\n\t\"R+\"\n\t\talternative\n\t\t\t\"A+\"\n\t\t\t\"B+\"\n");
        String kconfig = write(model, new KconfigModelOneWayTransformer());
        assertTrue(kconfig.contains("choice\n\tprompt \"ALT_0_R+\"\n"), kconfig);
        assertEquals(Set.of(Set.of("R_", "A_"), Set.of("R_", "B_")), KconfigConfigurations.of(kconfig));
    }

    @Test
    void replacementCanBeChanged() throws Exception {
        FeatureModel model = read(OPTIONAL);
        assertEquals(
                List.of("C", "InXXplace", "LHSXXRHS", "Root", "selectXX"),
                symbols(write(model, new KconfigModelOneWayTransformer("XX"))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "-", "a b"})
    void replacementHasToBeValid(String replacement) {
        assertThrows(IllegalArgumentException.class, () -> new KconfigModelOneWayTransformer(replacement));
        assertThrows(IllegalArgumentException.class, () -> new KconfigModelRoundtripTransformer(replacement));
    }

    /** The name of a menu is a text. */
    @Test
    void roundTripChangesSymbolsButNotMenus() throws Exception {
        String kconfig = write(read("""
				features
					"Kconfig-Root"
						mandatory
							"Bus options (PCI)" {abstract true}
								optional
									"A+" {prompt 'A'}
									B {prompt 'B'}
				constraints
					B => "A+"
				"""), new KconfigModelRoundtripTransformer());
        assertTrue(kconfig.contains("menu \"Bus options (PCI)\""), kconfig);
        assertEquals(List.of("A_", "B"), symbols(kconfig));
        assertTrue(kconfig.contains("depends on A_\n"), kconfig);
    }
}
