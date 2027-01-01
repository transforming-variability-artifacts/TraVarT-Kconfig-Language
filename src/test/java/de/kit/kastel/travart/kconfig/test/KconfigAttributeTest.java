/*******************************************************************************
 * This Source Code Form is subject to the terms of the Mozilla
 * Public License, v. 2.0. If a copy of the MPL was not distributed
 * with this file, You can obtain one at
 * https://mozilla.org/MPL/2.0/.
 *
 * Contributors:
 * 	@author Kevin Feichtinger
 *
 * Copyright 2026 Karlsruhe Institute of Technology (KIT)
 * KASTEL - Dependability of Software-intensive Systems
 * All rights reserved
 *******************************************************************************/
package de.kit.kastel.travart.kconfig.test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import at.jku.cps.travart.core.common.IModelTransformer;
import at.jku.cps.travart.core.helpers.TraVarTUtils;
import de.kit.kastel.travart.kconfig.io.KconfigModelDeserializer;
import de.kit.kastel.travart.kconfig.model.KconfigModel;
import de.kit.kastel.travart.kconfig.transformation.oneway.KconfigModelOneWayTransformer;
import de.kit.kastel.travart.kconfig.transformation.roundtrip.KconfigModelRoundtripTransformer;
import de.vill.model.Feature;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * The attributes of the features: ONE_WAY only writes the ones that say something
 * about the model, ROUNDTRIP also the ones that the way back needs.
 */
class KconfigAttributeTest {

    private static final String FILE = """
			mainmenu "Router"

			config MODULES
				bool "Modules"
				modules

			config A
				tristate "A" if MODULES
				default y

			config B
				bool "B"
				select A
				imply N1

			config N1
				bool

			config HEX
				hex "Hex"
				range 0x1 0xF

			choice
				prompt "Choice"
				tristate
				optional

				config X
					tristate "X"

				config Y
					tristate "Y"

			endchoice

			menu "Menu"
				visible if B

				config M
					bool "M"

			endmenu
			""";

    /** The names of the attributes of every feature. */
    private static Map<String, Set<String>> attributes(IModelTransformer<KconfigModel> strategy) throws Exception {
        Map<String, Set<String>> result = new TreeMap<>();
        for (Feature feature : TraVarTUtils.getFeatures(KconfigModuleTest.toUvl(FILE, strategy))) {
            result.put(
                    feature.getFeatureName(),
                    new TreeSet<>(feature.getAttributes().keySet()));
        }
        return result;
    }

    private static final Map<String, Set<String>> ONE_WAY = Map.ofEntries(
            Map.entry("Kconfig-Root", Set.of("abstract", "mainmenu")),
            Map.entry("MODULES", Set.of("modules", "prompt")),
            Map.entry("A", Set.of("default", "prompt", "visible")),
            Map.entry("A_MODULE", Set.of("module")),
            Map.entry("B", Set.of("imply", "prompt")),
            Map.entry("N1", Set.of("hidden")),
            Map.entry("HEX", Set.of("hex", "prompt", "range")),
            Map.entry("Choice", Set.of("abstract", "prompt")),
            Map.entry("X", Set.of("prompt")),
            Map.entry("X_MODULE", Set.of("module")),
            Map.entry("Y", Set.of("prompt")),
            Map.entry("Y_MODULE", Set.of("module")),
            Map.entry("Menu", Set.of("abstract", "visibleIf")),
            Map.entry("M", Set.of("prompt")));

    /** The attributes that only ROUNDTRIP writes. There is no source file, because the model is read from a text. */
    private static final Map<String, Set<String>> ONLY_ROUNDTRIP = Map.of(
            "Kconfig-Root", Set.of("factoryId", "name"),
            "A", Set.of("active"),
            "B", Set.of("hasSelectDep"),
            "Choice", Set.of("active", "optionalChoice"),
            "X", Set.of("active"),
            "Y", Set.of("active"));

    @Test
    void oneWayHasNoAttributesForTheWayBack() throws Exception {
        assertEquals(ONE_WAY, attributes(new KconfigModelOneWayTransformer()));
    }

    @Test
    void roundtripHasAllAttributes() throws Exception {
        Map<String, Set<String>> expected = new TreeMap<>();
        ONE_WAY.forEach((feature, names) -> {
            Set<String> all = new TreeSet<>(names);
            all.addAll(ONLY_ROUNDTRIP.getOrDefault(feature, Set.of()));
            expected.put(feature, all);
        });
        assertEquals(expected, attributes(new KconfigModelRoundtripTransformer()));
    }

    /** Only a model from a file has the attribute <code>sourceFile</code>. */
    @Test
    void sourceFileIsOnlyWrittenWithRoundtrip() throws Exception {
        KconfigModel model =
                new KconfigModelDeserializer().deserializeFromFile(Path.of("src/test/resources/Or.Kconfig"));
        assertFalse(TraVarTUtils.containsAttribute(
                new KconfigModelOneWayTransformer().transform(model).getRootFeature(), "sourceFile"));
        assertTrue(TraVarTUtils.containsAttribute(
                new KconfigModelRoundtripTransformer().transform(model).getRootFeature(), "sourceFile"));
    }
}
