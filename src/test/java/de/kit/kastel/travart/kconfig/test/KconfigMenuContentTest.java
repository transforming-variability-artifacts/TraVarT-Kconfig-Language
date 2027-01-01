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

import at.jku.cps.travart.core.exception.NotSupportedVariabilityTypeException;
import at.jku.cps.travart.core.io.UVLDeserializer;
import at.jku.cps.travart.core.io.UVLSerializer;
import de.kit.kastel.travart.kconfig.io.KconfigFormat;
import de.kit.kastel.travart.kconfig.io.KconfigModelDeserializer;
import de.kit.kastel.travart.kconfig.io.KconfigModelSerializer;
import de.kit.kastel.travart.kconfig.model.KconfigModel;
import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigBooleanChoice;
import de.kit.kastel.travart.kconfig.model.nodes.menu.KconfigMenuNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigBooleanNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigTristateNode;
import de.kit.kastel.travart.kconfig.plugin.KconfigPluginImpl;
import de.kit.kastel.travart.kconfig.transformation.roundtrip.KconfigModelRoundtripTransformer;
import de.vill.model.FeatureModel;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Checks what menus and choices can contain. A model that does not fit must stop
 * with a clear message, not with a ClassCastException.
 */
class KconfigMenuContentTest {

    private static KconfigModel read(String kconfig) throws Exception {
        return new KconfigModelDeserializer().deserialize(kconfig, KconfigFormat.getInstance());
    }

    private static KconfigModel roundTripFromUvl(String uvl) throws Exception {
        FeatureModel model = new UVLDeserializer().deserialize(uvl, UVLSerializer.UVL_FORMAT);
        return new KconfigModelRoundtripTransformer().transform(model);
    }

    /** For example "KconfigBooleanNode A in CH". */
    private static List<String> describe(KconfigModel model) {
        return model.getNodes().stream()
                .map(n -> n.getClass().getSimpleName() + " " + n.getName()
                        + (n.getEnclosingNode() == null
                                ? ""
                                : " in " + n.getEnclosingNode().getName()))
                .sorted()
                .toList();
    }

    @Test
    void menuContainsEveryNode() {
        KconfigMenuNode menu = new KconfigMenuNode("M", null);
        menu.addContent(new KconfigBooleanNode("A", menu));
        menu.addContent(new KconfigBooleanChoice("CH", menu));
        menu.addContent(new KconfigMenuNode("N", menu));
        assertEquals(3, menu.getContents().size());
    }

    @Test
    void choiceContainsOnlySymbols() {
        KconfigBooleanChoice choice = new KconfigBooleanChoice("CH", null);
        choice.addContent(new KconfigBooleanNode("A", choice));
        choice.addContent(new KconfigTristateNode("B", choice));
        KconfigBooleanChoice inner = new KconfigBooleanChoice("INNER", choice);
        assertThrows(IllegalArgumentException.class, () -> choice.addContent(inner));
        assertEquals(2, choice.getContents().size());
    }

    @ParameterizedTest
    @ValueSource(strings = {"bool", "tristate"})
    void choiceWithBoolAndTristateSymbolSurvivesRoundTrip(String type) throws Exception {
        String kconfig = """
				choice CH
					%s "CH"

					config A
						bool "A"

					config B
						tristate "B"

				endchoice
				""".formatted(type);
        FeatureModel uvl = new KconfigModelRoundtripTransformer().transform(read(kconfig));
        KconfigModel back = roundTripFromUvl(new UVLSerializer().serialize(uvl));
        assertEquals(describe(read(kconfig)), describe(back));
        assertEquals(describe(read(kconfig)), describe(read(new KconfigModelSerializer().serialize(back))));
    }

    @Test
    void unsupportedSymbolInMenuCanBeSkipped() throws Exception {
        KconfigModel model = read("""
				menu "M"

				config A
					bool "A"

				config N
					int "N"

				endmenu
				""");
        String written = new KconfigModelSerializer().serialize(model);
        assertTrue(written.contains("config A"), written);
    }

    @Test
    void orGroupWithoutTristateFeatureIsNotSupported() {
        assertMessageNames("P", """
				features
				    "Kconfig-Root"
				        optional
				            P
				                or
				                    A
				                    B
				""");
    }

    @ParameterizedTest
    @CsvSource({"alternative, alternative", "alternative, or", "or, alternative", "or, or"})
    void groupBelowMemberOfChoiceIsNotSupported(String outer, String inner) {
        assertMessageNames("A", """
				features
				    "Kconfig-Root"
				        optional
				            P
				                %s
				                    A
				                        %s
				                            A1 {active false}
				                            A2 {active false}
				                    B {active false}
				""".formatted(outer, inner));
    }

    @Test
    void choiceWithAnotherGroupIsNotSupported() {
        assertMessageNames("P", """
				features
				    "Kconfig-Root"
				        optional
				            P
				                alternative
				                    A
				                    B
				                optional
				                    C
				""");
    }

    private static void assertMessageNames(String feature, String uvl) {
        String message = assertThrows(NotSupportedVariabilityTypeException.class, () -> roundTripFromUvl(uvl))
                .getMessage();
        assertTrue(message.matches(".*\\b" + feature + "\\b.*"), message);
    }

    @Test
    void pluginReturnsStatistics() {
        assertNotNull(new KconfigPluginImpl().getStatistics());
    }
}
