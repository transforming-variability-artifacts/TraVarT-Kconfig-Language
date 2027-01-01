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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import at.jku.cps.travart.core.helpers.TraVarTUtils;
import at.jku.cps.travart.core.io.UVLDeserializer;
import at.jku.cps.travart.core.io.UVLSerializer;
import de.kit.kastel.travart.kconfig.io.KconfigFormat;
import de.kit.kastel.travart.kconfig.io.KconfigModelDeserializer;
import de.kit.kastel.travart.kconfig.io.KconfigModelSerializer;
import de.kit.kastel.travart.kconfig.model.KconfigModel;
import de.kit.kastel.travart.kconfig.transformation.oneway.KconfigModelOneWayTransformer;
import de.kit.kastel.travart.kconfig.transformation.roundtrip.KconfigModelRoundtripTransformer;
import de.vill.model.Feature;
import de.vill.model.FeatureModel;
import java.util.List;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Checks that the prompts of Kconfig survive the way to UVL and back, also when
 * the UVL model is written to a file and read again.
 */
class KconfigPromptTest {

    private static KconfigModel read(String kconfig) throws Exception {
        KconfigModel model = new KconfigModelDeserializer().deserialize(kconfig, KconfigFormat.getInstance());
        model.setName("Test");
        return model;
    }

    /** Also writes and reads the UVL text, because the library may change it. */
    private static FeatureModel toUvl(String kconfig) throws Exception {
        FeatureModel model = new KconfigModelRoundtripTransformer().transform(read(kconfig));
        return new UVLDeserializer().deserialize(new UVLSerializer().serialize(model), UVLSerializer.UVL_FORMAT);
    }

    private static KconfigModel toKconfig(String uvl) throws Exception {
        FeatureModel model = new UVLDeserializer().deserialize(uvl, UVLSerializer.UVL_FORMAT);
        return read(new KconfigModelSerializer().serialize(new KconfigModelOneWayTransformer().transform(model)));
    }

    @Test
    void promptBecomesAttribute() throws Exception {
        Feature feature = TraVarTUtils.getFeature(toUvl("config A\n\tbool \"Networking support\"\n\n"), "A");
        assertEquals("Networking support", TraVarTUtils.getAttributeValue(feature, "prompt"));
        assertFalse(TraVarTUtils.isHidden(feature));
    }

    @Test
    void separatePromptLineIsRead() throws Exception {
        assertEquals(
                "Networking",
                read("config A\n\tbool\n\tprompt \"Networking\"\n\n").get("A").getPrompt());
    }

    @Test
    void symbolWithoutPromptIsHidden() throws Exception {
        Feature feature = TraVarTUtils.getFeature(toUvl("config A\n\tbool\n\n"), "A");
        assertTrue(TraVarTUtils.isHidden(feature));
        assertNull(TraVarTUtils.getAttributeValue(feature, "prompt"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Networking support", "Say \\\"yes\\\" here", "Path C:\\\\linux", "a.b (c), {d} # e"})
    void roundTripKeepsPrompt(String prompt) throws Exception {
        String kconfig = "config A\n\tbool \"" + prompt + "\"\n\n";
        KconfigModel back = new KconfigModelRoundtripTransformer().transform(toUvl(kconfig));
        assertEquals(
                kconfig.strip(), new KconfigModelSerializer().serialize(back).strip());
    }

    @Test
    void roundTripKeepsMissingPrompt() throws Exception {
        String kconfig = "config A\n\tbool\n\n";
        KconfigModel back = new KconfigModelRoundtripTransformer().transform(toUvl(kconfig));
        assertEquals(
                kconfig.strip(), new KconfigModelSerializer().serialize(back).strip());
    }

    @Test
    void roundTripKeepsSelect() throws Exception {
        String kconfig =
                "config A\n\tbool\n\nconfig B\n\tbool \"B\"\n\tselect A if C\n\tselect C\n\nconfig C\n\tbool\n\n";
        KconfigModel back = new KconfigModelRoundtripTransformer().transform(toUvl(kconfig));
        String written = new KconfigModelSerializer().serialize(back);
        assertTrue(written.contains("\tselect A if C\n\tselect C\n"), written);
    }

    /** LogicNG uses the order of an equal formula that was created before, here of C || A. */
    @Test
    void selectIsNotMixedUp() throws Exception {
        String select = "\tselect A if !C\n";
        for (String options : List.of("\tdepends on C || A\n", "\tdepends on A || C\n")) {
            KconfigModel back = new KconfigModelRoundtripTransformer()
                    .transform(toUvl("config A\n\tbool \"A\"\n\n" + "config B\n\tbool \"B\"\n" + options
                            + "\nconfig C\n\tbool \"C\"\n\nconfig D\n\tbool \"D\"\n" + select));
            String written = new KconfigModelSerializer().serialize(back);
            assertTrue(written.contains(select), written);
        }
    }

    /** The form that older versions wrote. */
    @Test
    void oldFormOfSelectCanBeRead() throws Exception {
        KconfigModel back = new KconfigModelRoundtripTransformer()
                .transform(new UVLDeserializer().deserialize("""
				features
					Kconfig {name 'Kconfig'}
						optional
							A
							B {hasSelectDep 0}
							C
				constraints
					B => !C | A
				""", UVLSerializer.UVL_FORMAT));
        String written = new KconfigModelSerializer().serialize(back);
        assertTrue(written.contains("\tselect A if C\n"), written);
    }

    @Test
    void singleQuoteIsReplacedForNow() throws Exception {
        Feature feature = TraVarTUtils.getFeature(toUvl("config A\n\tbool \"chip's bug\"\n\n"), "A");
        assertEquals("chip\u2019s bug", TraVarTUtils.getAttributeValue(feature, "prompt"));
    }

    @Test
    @Disabled("Needs issue 7 of the UVL library. Then also remove KconfigPrompts.toUvlText and the test above")
    void singleQuoteIsKept() throws Exception {
        Feature feature = TraVarTUtils.getFeature(toUvl("config A\n\tbool \"chip's bug\"\n\n"), "A");
        assertEquals("chip's bug", TraVarTUtils.getAttributeValue(feature, "prompt"));
    }

    @Test
    void uvlFeatureIsShownWithPromptNameOrNotAtAll() throws Exception {
        KconfigModel model = toKconfig("""
				features
					Root
						optional
							A {prompt 'Networking support'}
							B
							C {hidden true}
				""");
        assertEquals("Networking support", model.get("A").getPrompt());
        assertEquals("B", model.get("B").getPrompt());
        assertNull(model.get("C").getPrompt());
    }
}
