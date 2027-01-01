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
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Comparisons in conditions, for example <code>A=y</code>, <code>N&lt;5</code> or <code>S="text"</code>. */
class KconfigComparisonTest {

    private static final String AB = "config A\n\tbool \"A\"\n\nconfig B\n\tbool \"B\"\n\n";
    private static final String NUMBERS = "config N\n\tint \"N\"\n\nconfig M\n\tint \"M\"\n\nconfig H\n\thex \"H\"\n\n"
            + "config S\n\tstring \"S\"\n\nconfig T\n\tstring \"T\"\n\n";
    private static final String X = "config X\n\tbool \"X\"\n\tdepends on ";

    private static KconfigModel read(String kconfig) throws Exception {
        return new KconfigModelDeserializer().deserialize(kconfig, KconfigFormat.getInstance());
    }

    /** Also writes the feature model to text and reads it again. */
    private static FeatureModel toUvl(String kconfig, IModelTransformer<KconfigModel> strategy) throws Exception {
        FeatureModel model = strategy.transform(read(kconfig));
        return new UVLDeserializer().deserialize(new UVLSerializer().serialize(model), UVLSerializer.UVL_FORMAT);
    }

    private static String roundTrip(String kconfig) throws Exception {
        var strategy = new KconfigModelRoundtripTransformer();
        return new KconfigModelSerializer().serialize(strategy.transform(toUvl(kconfig, strategy)));
    }

    /** The fixed UVL library writes !A instead of !(A). */
    private static List<String> constraints(FeatureModel model) {
        return model.getOwnConstraints().stream()
                .map(c -> c.toString().replaceAll("!(\\w+)", "!($1)"))
                .toList();
    }

    /** The words of all lines, sorted. The order of the definitions has no meaning. */
    private static List<String> lines(String kconfig) {
        return kconfig.lines()
                .map(String::strip)
                .filter(l -> !l.isEmpty())
                .sorted()
                .toList();
    }

    /** Every comparison with a bool symbol or an undefined one can be replaced. U and V are not defined. */
    @ParameterizedTest
    @CsvSource(
            delimiter = '#',
            value = {
                "A=y # A",
                "A!=y # !A",
                "A=n # !A",
                "A!=n # A",
                "A=\"y\" # A",
                "y=A # A",
                "A=m # n",
                "A!=m # y",
                "A=text # n",
                "A=0 # !A",
                "A=2 # A",
                "A=B # A && B || !A && !B",
                "A!=B # A && !B || !A && B",
                "!A=y # !A",
                "A=y && B!=y # A && !B",
                "U=n # n",
                "U!=n # y",
                "U=y # n",
                "U=V # n",
                "U!=V # y",
                "U=U # y",
                "\"a\"=\"a\" # y",
                "\"a\"!=\"a\" # n",
                "U=\"U\" # y"
            })
    void comparisonWithoutNumber(String comparison, String same) throws Exception {
        Set<Set<String>> expected = KconfigConfigurations.of(AB + X + same + "\n");
        String kconfig = AB + X + comparison + "\n";
        for (IModelTransformer<KconfigModel> strategy :
                List.of(new KconfigModelOneWayTransformer(), new KconfigModelRoundtripTransformer())) {
            Set<Set<String>> actual = UvlConfigurations.of(toUvl(kconfig, strategy)).stream()
                    .map(c -> c.stream().filter(Set.of("A", "B", "X")::contains).collect(Collectors.toSet()))
                    .collect(Collectors.toSet());
            assertEquals(expected, actual);
        }
        assertEquals(expected, KconfigConfigurations.of(roundTrip(kconfig)));
    }

    /** Without a value, a number or text is the same as an empty text in Kconfig. */
    @ParameterizedTest
    @CsvSource(
            delimiter = '#',
            quoteCharacter = '`',
            value = {
                "N=5 # N & N == 5",
                "N!=5 # !(N & N == 5)",
                "N<5 # !(N) | N < 5",
                "N<=5 # !(N) | N <= 5",
                "N>5 # N & N > 5",
                "N>=-5 # N & N >= -5",
                "5<N # N & N > 5",
                "N=0x10 # N & N == 16",
                "N=\"5\" # N & N == 5",
                "N=n # N & N == 0",
                "N=y # N & N == 2",
                "H=16 # H & H == 16",
                "H=0x10 # H & H == 16",
                "H=ff # H & H == 255",
                "N=M # !(N) & !(M) | N & M & N == M",
                "N<M # !(N) & M | N & M & N < M",
                "S=\"a b\" # S & S == 'a b'",
                "S=text # S & S == 'text'",
                "S=\"5\" # S & S == '5'",
                "S=\"\" # !(S) | S == ' '",
                "S=T # !(S) & !(T) | S & T & S == T"
            })
    void comparisonWithANumberOrText(String comparison, String constraint) throws Exception {
        assertEquals(
                List.of("X => " + constraint),
                constraints(toUvl(NUMBERS + X + comparison + "\n", new KconfigModelRoundtripTransformer())));
    }

    @Test
    void numberIsNeverEqualToAnotherText() throws Exception {
        assertEquals(
                List.of("!(X)"), constraints(toUvl(NUMBERS + X + "N=text\n", new KconfigModelRoundtripTransformer())));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "N=5",
                "N!=5",
                "N<5",
                "N<=5",
                "!(N>5)",
                "H=0x10",
                "H!=0xff",
                "N=M",
                "N>=M",
                "S=\"a b\"",
                "S!=\"\"",
                "S=\"say \\\"hi\\\"\"",
                "S=T",
                "N=5 && S!=\"a\"",
                "N=5 || M=6",
                "A && N=5"
            })
    void roundTripWritesTheSameFile(String condition) throws Exception {
        for (String file : List.of(
                X + condition + "\n",
                "if " + condition + "\n\nconfig X\n\tbool \"X\"\n\nendif\n",
                "menu \"Q\"\n\tdepends on " + condition + "\n\nconfig X\n\tbool \"X\"\n\nendmenu\n",
                "config X\n\tbool \"X\" if " + condition + "\n\tdefault y\n",
                "config X\n\tbool\n\tdefault y if " + condition + "\n",
                "config X\n\tbool \"X\"\n\tselect B if " + condition + "\n",
                "config K\n\tint \"K\"\n\tdepends on " + condition + "\n\nconfig X\n\tbool \"X\"\n")) {
            assertEquals(lines(AB + NUMBERS + file), lines(roundTrip(AB + NUMBERS + file)));
        }
    }

    /** The type of a symbol is only known when the complete file was read. */
    @Test
    void symbolIsDefinedLater() throws Exception {
        assertEquals(
                Set.of(Set.of(), Set.of("A"), Set.of("B"), Set.of("A", "B"), Set.of("A", "X"), Set.of("A", "B", "X")),
                KconfigConfigurations.of(roundTrip(X + "A=y\n\n" + AB)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"TRI<A", "A<B", "S<\"a\"", "N=S", "N=A", "N=0xC0000000"})
    void unsupportedComparisonIsAnError(String comparison) {
        String kconfig = AB + NUMBERS + "config TRI\n\ttristate \"TRI\"\n\n" + X + comparison + "\n";
        String message =
                assertThrows(IllegalStateException.class, () -> read(kconfig)).getMessage();
        assertTrue(message.contains("is not supported for"), message);
    }

    @Test
    void comparisonThatKconfigCannotExpressIsLeftOut() throws Exception {
        FeatureModel model = new UVLDeserializer().deserialize("""
				features
					"Kconfig-Root"
						mandatory
							Integer N {prompt 'N'}
							Integer M {prompt 'M'}
						optional
							A {prompt 'A'}
				constraints
					A => N + M > 5
					A => N > 5
				""", UVLSerializer.UVL_FORMAT);
        String kconfig =
                new KconfigModelSerializer().serialize(new KconfigModelRoundtripTransformer().transform(model));
        assertEquals(
                List.of("depends on N>5"),
                lines(kconfig).stream().filter(l -> l.startsWith("depends")).toList());
    }
}
