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
import static org.junit.jupiter.api.Assertions.assertThrows;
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
import de.vill.model.FeatureType;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Symbols with the type int, hex and string. They have a value exactly if their conditions are met. */
class KconfigNumberAndTextTest {

    private static final String AB = "config A\n\tbool \"A\"\n\nconfig B\n\tbool \"B\"\n\n";

    private static KconfigModel read(String kconfig) throws Exception {
        return new KconfigModelDeserializer().deserialize(kconfig, KconfigFormat.getInstance());
    }

    /** Also writes the feature model to text and reads it again. */
    private static FeatureModel toUvl(String kconfig) throws Exception {
        FeatureModel model = new KconfigModelRoundtripTransformer().transform(read(kconfig));
        return new UVLDeserializer().deserialize(new UVLSerializer().serialize(model), UVLSerializer.UVL_FORMAT);
    }

    private static String symbol(String options) {
        return "config N\n\t" + options.replace("\n", "\n\t") + "\n\n";
    }

    private static Set<String> constraints(FeatureModel model) {
        return model.getOwnConstraints().stream().map(Object::toString).collect(Collectors.toSet());
    }

    /** The words of all lines, sorted. The order of the definitions has no meaning. */
    private static List<String> lines(String kconfig) {
        return kconfig.lines()
                .map(String::strip)
                .filter(l -> !l.isEmpty())
                .sorted()
                .toList();
    }

    @ParameterizedTest
    @CsvSource({"int, INT", "hex, INT", "string, STRING"})
    void type(String kconfigType, FeatureType type) throws Exception {
        Feature feature = TraVarTUtils.getFeature(toUvl(symbol(kconfigType + " \"N\"")), "N");
        assertEquals(type, feature.getFeatureType());
        assertEquals("hex".equals(kconfigType) ? true : null, TraVarTUtils.getAttributeValue(feature, "hex"));
    }

    /** The user cannot switch the symbol off, so the conditions decide when the feature is there. */
    @ParameterizedTest
    @CsvSource(
            delimiter = '#',
            value = {
                "int \"N\" # N,NA,NB,NAB",
                "int \"N\";depends on A # ,NA,B,NAB",
                "int \"N\";depends on A || B # ,NA,NB,NAB",
                "int \"N\";depends on A;depends on !B # ,NA,B,AB",
                "int \"N\";depends on n # ,A,B,AB",
                "int \"N\";depends on U || A # ,NA,B,NAB",
                // Without a visible prompt, it needs a default value
                "int \"N\" if A # ,NA,B,NAB",
                "int \"N\" if A;default 5 # N,NA,NB,NAB",
                "int;default 5 # N,NA,NB,NAB",
                "int # ,A,B,AB",
                "string;default \"x\" if A;default \"y\" if B # ,NA,NB,NAB",
                "string;default \"x\" if A;depends on B # ,A,B,NAB"
            })
    void featureIsThereIfTheConditionsAreMet(String options, String expected) throws Exception {
        Set<String> actual = UvlConfigurations.of(
                        toUvl(AB + symbol(options.strip().replace(";", "\n"))))
                .stream()
                .map(c -> List.of("N", "A", "B").stream().filter(c::contains).collect(Collectors.joining()))
                .collect(Collectors.toSet());
        assertEquals(Set.of(expected.strip().split(",")), actual);
    }

    /** In a condition, a number always counts as n. */
    @ParameterizedTest
    @ValueSource(strings = {"depends on N", "depends on A && N", "depends on N || U"})
    void numberInACondition(String condition) throws Exception {
        String kconfig = AB + symbol("int \"N\"\ndefault 5") + "config X\n\tbool \"X\"\n\t" + condition + "\n";
        assertTrue(UvlConfigurations.of(toUvl(kconfig)).stream().noneMatch(c -> c.contains("X")));
    }

    @Test
    void rangeIsAConstraint() throws Exception {
        assertEquals(
                Set.of("N => N >= 1 & N <= 1024"), constraints(toUvl(symbol("int \"N\"\nrange 1 1024\ndefault 5"))));
        assertEquals(Set.of("N => N >= 16 & N <= 255"), constraints(toUvl(symbol("hex \"N\"\nrange 0x10 0xff"))));
        // Only the first range whose condition is met is used
        assertEquals(
                Set.of("N & A => N >= 1 & N <= 5", "N & !(A) => N >= 2 & N <= 9"),
                withoutBrackets(toUvl(AB + symbol("int \"N\"\nrange 1 5 if A\nrange 2 9"))));
    }

    /** The fixed UVL library writes !A instead of !(A). */
    private static Set<String> withoutBrackets(FeatureModel model) {
        return constraints(model).stream()
                .map(c -> c.replaceAll("!(\\w+)", "!($1)"))
                .collect(Collectors.toSet());
    }

    /** When the user does not see the symbol, the default decides the value. */
    @Test
    void valueWithoutPromptIsAConstraint() throws Exception {
        assertEquals(Set.of("N => N == 5"), constraints(toUvl(symbol("int\ndefault 5"))));
        assertEquals(Set.of("N => N == 5"), constraints(toUvl(symbol("def_int 5"))));
        assertEquals(Set.of("N => N == 26"), constraints(toUvl(symbol("hex\ndefault 0x1A"))));
        assertEquals(Set.of("N => N == 'a b'"), constraints(toUvl(symbol("string\ndefault \"a b\""))));
        assertEquals(
                Set.of("N & A => N == 1", "N & !(A) => N == 2"),
                withoutBrackets(toUvl(AB + symbol("int\ndefault 1 if A\ndefault 2"))));
        assertEquals(Set.of("N & !(A) => N == 7"), withoutBrackets(toUvl(AB + symbol("int \"N\" if A\ndefault 7"))));
        assertEquals(Set.of(), constraints(toUvl(symbol("int \"N\"\ndefault 5"))));
    }

    /** Kconfig changes a default outside of the range to the nearest limit. */
    @Test
    void defaultOutsideOfTheRange() throws Exception {
        assertTrue(constraints(toUvl(symbol("int\nrange 1 10\ndefault 50"))).contains("N => N == 10"));
        assertTrue(constraints(toUvl(symbol("int\nrange 1 10\ndefault -5"))).contains("N => N == 1"));
    }

    @Test
    void defaultIsAnotherNumber() throws Exception {
        assertEquals(
                Set.of("N & M => N == M"), constraints(toUvl("config M\n\tint \"M\"\n\n" + symbol("int\ndefault M"))));
    }

    /** The UVL library can only read numbers with 32 bits. */
    @Test
    void largeNumberHasNoConstraint() throws Exception {
        FeatureModel model = toUvl(symbol("hex\ndefault 0xC0000000"));
        assertEquals(Set.of(), constraints(model));
        assertEquals("0xC0000000", TraVarTUtils.getAttributeValue(TraVarTUtils.getFeature(model, "N"), "default"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "int \"N\"",
                "int \"N\"\ndefault 5\nrange 1 10",
                "int \"N\" if A\nrange 1 10 if B\nrange 2 20\ndefault 5",
                "hex \"Base\"\ndefault 0x00C0\nrange 0x10 0xFFFF\ndepends on A",
                "hex\ndefault 0xC0000000",
                "int\ndefault 1 if A\ndefault 2",
                "int \"N\"\ndepends on A || !B",
                "int \"N\"\ndepends on A\ndepends on B",
                "int \"N\"\ndepends on n",
                "string \"N\"\ndefault \"\"",
                "string \"N\"\ndefault \"a; b if c\"\ndepends on A",
                "string\ndefault \"say \\\"hi\\\"\" if A",
                "string \"N\"\ndefault \"x\" if A\ndefault \"y\""
            })
    void roundTripWritesTheSameFile(String options) throws Exception {
        for (String kconfig : List.of(
                AB + symbol(options),
                AB + "menu \"M\"\n\n" + symbol(options) + "endmenu\n",
                AB + "if A || B\n\n" + symbol(options) + "endif\n")) {
            String back = new KconfigModelSerializer()
                    .serialize(new KconfigModelRoundtripTransformer().transform(toUvl(kconfig)));
            assertEquals(lines(kconfig), lines(back));
        }
    }

    @Test
    void textInSingleQuotes() throws Exception {
        String back = new KconfigModelSerializer().serialize(read(symbol("string \"N\"\ndefault 'say \"hi\"'")));
        assertTrue(back.contains("default \"say \\\"hi\\\"\"\n"), back);
    }

    /** The constraints of the range and of the default do not have to be written a second time. */
    @Test
    void oneWayWritesTheSameNumber() throws Exception {
        String back = new KconfigModelSerializer()
                .serialize(new KconfigModelOneWayTransformer()
                        .transform(toUvl(symbol("int \"N\"\ndefault 5\nrange 1 10"))));
        assertTrue(back.contains("config N\n\tint \"N\"\n\trange 1 10\n\tdefault 5\n"), back);
        assertFalse(back.contains("NCheck"), back);
    }

    /** Writes a Kconfig file to UVL and back with ONEWAY. */
    private static String oneWay(String kconfig) throws Exception {
        return new KconfigModelSerializer().serialize(new KconfigModelOneWayTransformer().transform(toUvl(kconfig)));
    }

    /** The value depends on B, so B must not react to the value. */
    @Test
    void oneWayKeepsTheLinesOfAHiddenNumber() throws Exception {
        String lines = "\trange 5 11 if B\n\trange 1 3\n\tdefault 1 if B\n\tdefault 2\n";
        String back = oneWay(
                "config B\n\tbool \"B\"\n\nconfig N\n\tint\n" + lines + "\nconfig X\n\tbool \"X\"\n\tdepends on N=5\n");
        assertTrue(back.contains("config N\n\tint\n" + lines), back);
        assertTrue(back.contains("config B\n\tbool \"B\"\n\tdepends on Kconfig_Root\n\n"), back);
    }

    @Test
    void oneWayReadsPromptConditionsWithNumbers() throws Exception {
        String back = oneWay("config N\n\tint \"N\"\n\tdefault 3\n\nconfig X\n\tbool \"X\" if N<5\n\tdefault y\n");
        assertTrue(back.contains("config X\n\tbool \"X\" if N<5\n\tdefault y\n\tdepends on Kconfig_Root\n\n"), back);
    }

    @Test
    void numberInAChoiceIsAnError() {
        String kconfig = "choice\n\tprompt \"C\"\n\n" + symbol("int \"N\"") + "endchoice\n";
        assertThrows(IllegalArgumentException.class, () -> read(kconfig));
    }
}
