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

import at.jku.cps.travart.core.helpers.TraVarTUtils;
import at.jku.cps.travart.core.io.UVLDeserializer;
import at.jku.cps.travart.core.io.UVLSerializer;
import de.kit.kastel.travart.kconfig.io.KconfigFormat;
import de.kit.kastel.travart.kconfig.io.KconfigModelDeserializer;
import de.kit.kastel.travart.kconfig.io.KconfigModelSerializer;
import de.kit.kastel.travart.kconfig.model.KconfigModel;
import de.kit.kastel.travart.kconfig.transformation.roundtrip.KconfigModelRoundtripTransformer;
import de.vill.model.Feature;
import de.vill.model.FeatureModel;
import de.vill.model.Group.GroupType;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Checks where <code>depends on</code> places a feature in the UVL model, and
 * that nothing is lost on the way back to Kconfig.
 */
class KconfigDependsOnTest {

    private static final String MODEL = """
			config P
				bool "P"

			config A
				bool "A"
				depends on P

			config T
				tristate "T"
				depends on P

			choice CH
				bool "CH"
				depends on P

				config X
					bool "X"

				config Y
					bool "Y"

			endchoice

			menu "M"
				depends on P

			config B
				bool "B"

			endmenu
			""";

    private static KconfigModel read(String kconfig) throws Exception {
        KconfigModel model = new KconfigModelDeserializer().deserialize(kconfig, KconfigFormat.getInstance());
        model.setName("Test");
        return model;
    }

    private static FeatureModel toUvl(String kconfig) throws Exception {
        FeatureModel model = new KconfigModelRoundtripTransformer().transform(read(kconfig));
        return new UVLDeserializer().deserialize(new UVLSerializer().serialize(model), UVLSerializer.UVL_FORMAT);
    }

    /** For example "config A depends on P", with the type and the enclosing node. */
    private static List<String> describe(KconfigModel model) {
        Stream<String> nodes = model.getNodes().stream()
                .map(n -> n.getClass().getSimpleName() + " " + n.getName()
                        + (n.getEnclosingNode() == null
                                ? ""
                                : " in " + n.getEnclosingNode().getName()));
        Stream<String> dependencies = model.getInnerGraph().dependencies().entries().stream()
                .map(e -> e.getKey().getName() + " depends on " + e.getValue().getLeft());
        return Stream.concat(nodes, dependencies).sorted().toList();
    }

    private static List<String> children(Feature parent, GroupType type) {
        return TraVarTUtils.getChildren(parent, type).stream()
                .map(Feature::getFeatureName)
                .sorted()
                .toList();
    }

    @Test
    void onlyChoicesAndMenusAreMandatory() throws Exception {
        Feature parent = TraVarTUtils.getFeature(toUvl(MODEL), "P");
        assertEquals(List.of("A", "T"), children(parent, GroupType.OPTIONAL));
        assertEquals(List.of("CH", "M"), children(parent, GroupType.MANDATORY));
    }

    @Test
    void roundTripKeepsAllDependencies() throws Exception {
        KconfigModel back = new KconfigModelRoundtripTransformer().transform(toUvl(MODEL));
        assertEquals(describe(read(MODEL)), describe(back));
    }

    @Test
    void roundTripKeepsSeveralDependsOn() throws Exception {
        String kconfig = """
				config P
					bool "P"

				config Q
					bool "Q"

				config A
					bool "A"
					depends on P
					depends on Q
					depends on P || Q

				config T
					tristate "T"
					depends on Q
					depends on P

				menu "M"
					depends on P
					depends on Q

				config B
					bool "B"

				endmenu
				""";
        FeatureModel uvl = toUvl(kconfig);
        assertEquals(
                List.of("A", "M"),
                Stream.concat(
                                children(TraVarTUtils.getFeature(uvl, "P"), GroupType.OPTIONAL).stream(),
                                children(TraVarTUtils.getFeature(uvl, "P"), GroupType.MANDATORY).stream())
                        .toList());
        assertEquals(describe(read(kconfig)), describe(new KconfigModelRoundtripTransformer().transform(uvl)));
    }

    @Test
    void symbolThatDependsOnContentOfMenuIsKept() throws Exception {
        String kconfig = """
				menu "M"

				config A
					bool "A"

				endmenu

				config B
					bool "B"
					depends on A
				""";
        KconfigModel back = new KconfigModelRoundtripTransformer().transform(toUvl(kconfig));
        assertEquals(describe(read(kconfig)), describe(back));
        // The symbol must also be written to the file
        assertEquals(describe(read(kconfig)), describe(read(new KconfigModelSerializer().serialize(back))));
    }
}
