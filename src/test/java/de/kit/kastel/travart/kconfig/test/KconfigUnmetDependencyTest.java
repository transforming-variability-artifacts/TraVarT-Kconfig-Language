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

import at.jku.cps.travart.core.common.IModelTransformer;
import de.kit.kastel.travart.kconfig.io.KconfigFormat;
import de.kit.kastel.travart.kconfig.io.KconfigModelDeserializer;
import de.kit.kastel.travart.kconfig.model.KconfigModel;
import de.kit.kastel.travart.kconfig.transformation.KconfigModules;
import de.kit.kastel.travart.kconfig.transformation.oneway.KconfigModelOneWayTransformer;
import de.kit.kastel.travart.kconfig.transformation.roundtrip.KconfigModelRoundtripTransformer;
import de.kit.kastel.travart.kconfig.transformation.roundtrip.KconfigUnmetDependencies;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A select that ignores depends on is an error in the Kconfig file. */
class KconfigUnmetDependencyTest {

    private static final String DE = "config D\n\tbool \"D\"\n\nconfig E\n\tbool \"E\"\n\n";

    private static KconfigModel read(String kconfig) throws Exception {
        return new KconfigModelDeserializer().deserialize(kconfig, KconfigFormat.getInstance());
    }

    private static List<String> find(KconfigModel model) {
        return KconfigUnmetDependencies.find(KconfigModules.addTo(model.getInnerGraph()), model.getInnerGraph());
    }

    /** A depends on D, or is in a menu that does. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "config A\n\tbool \"A\"\n\tdepends on D\n",
                "config A\n\tbool\n\tdepends on D\n",
                "config A\n\tbool \"A\" if E\n\tdefault y\n\tdepends on D\n",
                "if D\n\nconfig A\n\tbool \"A\"\n\nendif\n",
                "menu \"M\"\n\tdepends on D\n\nconfig A\n\tbool \"A\"\n\nendmenu\n"
            })
    void featureModelDoesNotAllowTheError(String a) throws Exception {
        String kconfig = DE + a + "\nconfig B\n\tbool \"B\"\n\tselect A\n";
        assertEquals(List.of("A depends on D, but is also selected by B"), find(read(kconfig)));
        Set<Set<String>> all = KconfigConfigurations.of(kconfig);
        Set<Set<String>> correct =
                all.stream().filter(c -> !c.contains("B") || c.contains("D")).collect(Collectors.toSet());
        for (IModelTransformer<KconfigModel> strategy :
                List.of(new KconfigModelOneWayTransformer(), new KconfigModelRoundtripTransformer())) {
            assertEquals(
                    correct,
                    UvlConfigurations.of(strategy.transform(read(kconfig))).stream()
                            .map(c -> c.stream()
                                    .filter(Set.of("A", "B", "D", "E")::contains)
                                    .collect(Collectors.toSet()))
                            .collect(Collectors.toSet()));
        }
    }

    /** The other symbol already ensures that the condition is met. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "\tdepends on D\n\tselect A\n",
                "\tdepends on D && E\n\tselect A\n",
                "\tselect A if D\n",
                "\tselect D\n\tselect A\n",
                "\tdepends on !D && D\n\tselect A\n"
            })
    void conditionIsAlwaysMet(String options) throws Exception {
        assertEquals(
                List.of(),
                find(read(DE + "config A\n\tbool \"A\"\n\tdepends on D\n\nconfig B\n\tbool \"B\"\n" + options)));
    }

    /** The check must not stop because of a default value that the transformation does not need. */
    @Test
    void unsupportedDefaultValueIsNotRead() throws Exception {
        assertEquals(List.of(), find(read(DE + """
				config T
					tristate "T"

				config A
					bool "A"
					default y if T=y
				""")));
    }

    @Test
    void choiceIgnoresSelect() throws Exception {
        assertEquals(List.of(), find(read(DE + """
				choice
					prompt "C"

				config A
					bool "A"
					depends on D

				config A2
					bool "A2"

				endchoice

				config B
					bool "B"
					select A
				""")));
    }
}
