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
import static org.junit.jupiter.api.Assertions.assertTrue;

import at.jku.cps.travart.core.common.IModelTransformer;
import at.jku.cps.travart.core.helpers.TraVarTUtils;
import at.jku.cps.travart.core.io.UVLDeserializer;
import at.jku.cps.travart.core.io.UVLSerializer;
import de.kit.kastel.travart.kconfig.io.KconfigModelSerializer;
import de.kit.kastel.travart.kconfig.model.KconfigModel;
import de.kit.kastel.travart.kconfig.transformation.oneway.KconfigModelOneWayTransformer;
import de.kit.kastel.travart.kconfig.transformation.roundtrip.KconfigModelRoundtripTransformer;
import de.vill.model.FeatureModel;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The root feature is called <code>Kconfig-Root</code>. This is not a valid name
 * for a symbol.
 */
class KconfigRootTest {

    private static List<IModelTransformer<KconfigModel>> strategies() {
        return List.of(new KconfigModelOneWayTransformer(), new KconfigModelRoundtripTransformer());
    }

    private static String symbol(String name) {
        return "config " + name + "\n\tbool \"" + name + "\"\n\n";
    }

    /** The configurations without the root. */
    private static Set<Set<String>> configurations(FeatureModel model) {
        String root = model.getRootFeature().getFeatureName();
        return UvlConfigurations.of(model).stream()
                .map(c -> c.stream().filter(f -> !f.equals(root)).collect(Collectors.toSet()))
                .collect(Collectors.toSet());
    }

    @ParameterizedTest
    @ValueSource(strings = {"A", "Kconfig", "Kconfig_Root"})
    void noSymbolHasTheNameOfTheRoot(String symbol) throws Exception {
        for (IModelTransformer<KconfigModel> strategy : strategies()) {
            FeatureModel model = KconfigModuleTest.toUvl(symbol(symbol), strategy);
            assertEquals("Kconfig-Root", model.getRootFeature().getFeatureName());
            assertEquals(Set.of(Set.of(), Set.of(symbol)), configurations(model));
        }
    }

    @Test
    void menuWithTheNameOfTheRoot() throws Exception {
        String file = "menu \"Kconfig-Root\"\n\n" + symbol("A") + "endmenu\n";
        FeatureModel model = KconfigModuleTest.toUvl(file, new KconfigModelRoundtripTransformer());
        assertNotNull(TraVarTUtils.getFeature(model, "Kconfig-Root_2"));
        KconfigModuleTest.assertSameFile(file);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "config Kconfig\n\tbool \"Kconfig\"\n",
                "config Kconfig\n\tbool\n\tdefault y\n",
                "config Kconfig\n\tbool \"Kconfig\"\n\nconfig Kconfig_2\n\tbool \"Kconfig_2\"\n",
                "config Kconfig\n\ttristate \"Kconfig\"\n\nmenu \"Menu\"\n\tdepends on Kconfig\n\nconfig A\n\tbool \"A\"\n\nendmenu\n\nconfig B\n\tbool \"B\"\n\tselect Kconfig\n",
                "config A\n\tbool \"A\"\n\tdepends on Kconfig || !B\n\nconfig B\n\tbool \"B\"\n",
                "menu \"Kconfig\"\n\nconfig Kconfig\n\tbool \"Kconfig\"\n\nendmenu\n"
            })
    void roundTripWritesTheSameFile(String file) throws Exception {
        KconfigModuleTest.assertSameFile(file);
    }

    /** ONEWAY writes a symbol for the root. */
    @Test
    void fileWrittenByOneWayCanBeReadAgain() throws Exception {
        IModelTransformer<KconfigModel> strategy = new KconfigModelOneWayTransformer();
        FeatureModel model = KconfigModuleTest.toUvl(symbol("A") + symbol("B") + "\tdepends on A\n", strategy);
        String written = new KconfigModelSerializer().serialize(strategy.transform(model));
        assertTrue(written.contains("config Kconfig_Root\n"), written);
        Set<Set<String>> actual = configurations(KconfigModuleTest.toUvl(written, strategy)).stream()
                .map(c -> c.stream().filter(s -> !s.equals("Kconfig_Root")).collect(Collectors.toSet()))
                .collect(Collectors.toSet());
        assertEquals(configurations(model), actual);
    }

    /** Older versions called the root Kconfig. */
    @Test
    void olderUvlFileCanStillBeRead() throws Exception {
        assertEquals(
                "config A\n\tbool \"A\"",
                write("features\n\tKconfig {name 'Kconfig', abstract true}\n\t\toptional\n\t\t\tA {prompt 'A'}\n"));
    }

    /** Without the attribute, the root was not added by the transformation. */
    @Test
    void rootOfAUvlModelIsKept() throws Exception {
        assertTrue(write("features\n\tKconfig\n\t\toptional\n\t\t\tA\n").contains("config Kconfig\n"));
    }

    private static String write(String uvl) throws Exception {
        FeatureModel model = new UVLDeserializer().deserialize(uvl, UVLSerializer.UVL_FORMAT);
        return new KconfigModelSerializer()
                .serialize(new KconfigModelRoundtripTransformer().transform(model))
                .strip();
    }
}
