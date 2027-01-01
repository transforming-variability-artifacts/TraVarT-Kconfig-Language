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
import static org.junit.jupiter.api.Assertions.assertTrue;

import at.jku.cps.travart.core.io.UVLDeserializer;
import at.jku.cps.travart.core.io.UVLSerializer;
import de.kit.kastel.travart.kconfig.io.KconfigFormat;
import de.kit.kastel.travart.kconfig.io.KconfigModelDeserializer;
import de.kit.kastel.travart.kconfig.io.KconfigModelSerializer;
import de.kit.kastel.travart.kconfig.transformation.oneway.KconfigModelOneWayTransformer;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Integer and String features of UVL models become numbers and texts in Kconfig (ONEWAY). */
class UvlNumberAndTextTest {

    /** N, M, S and T are always there, O is optional. */
    private static final String FEATURES = """
			features
				Root
					mandatory
						Integer N
						Integer M
						String S
						String T
					optional
						A
						B
						Integer O
			constraints
			""";

    private static String toKconfig(String uvl) throws Exception {
        String result = new KconfigModelSerializer()
                .serialize(new KconfigModelOneWayTransformer()
                        .transform(new UVLDeserializer().deserialize(uvl, UVLSerializer.UVL_FORMAT)));
        // Every file must be valid for our own reader
        new KconfigModelDeserializer().deserialize(result, KconfigFormat.getInstance());
        return result;
    }

    private static String withConstraint(String constraint) throws Exception {
        return toKconfig(FEATURES + "\t" + constraint + "\n");
    }

    /** Returns the lines of one symbol, without the ones that are the same in all tests. */
    private static List<String> symbol(String kconfig, String name) {
        return Arrays.stream(kconfig.split("\\n\\s*\\n"))
                .filter(b -> b.strip().startsWith("config " + name + "\n"))
                .flatMap(b -> b.strip().lines().skip(1).map(String::strip))
                .filter(l -> !l.equals("depends on Root"))
                .toList();
    }

    @ParameterizedTest
    @CsvSource(
            quoteCharacter = '`',
            value = {"Integer N, int, 0", "Integer N {hex true}, hex, 0x0"})
    void mandatoryNumber(String feature, String type, String value) throws Exception {
        String kconfig = toKconfig("features\n\tRoot\n\t\tmandatory\n\t\t\t" + feature + "\n");
        assertEquals(List.of(type + " \"N\"", "default " + value), symbol(kconfig, "N"));
        assertFalse(kconfig.contains("Check"), kconfig);
    }

    @ParameterizedTest
    @ValueSource(strings = {"optional", "or", "alternative", "[0..1]"})
    void numberThatCanBeLeftOut(String group) throws Exception {
        String kconfig = toKconfig("features\n\tRoot\n\t\t" + group
                + "\n\t\t\tInteger N {prompt 'Number', default '7'}\n\t\t\tA\n\t\t\tString S\n");
        assertTrue(symbol(kconfig, "NCheck").getFirst().startsWith("bool \"Number\""), kconfig);
        assertEquals(List.of("int \"Number\"", "default 7", "depends on NCheck"), symbol(kconfig, "N"));
        assertEquals(List.of("string \"S\"", "depends on SCheck"), symbol(kconfig, "S"));
    }

    /** A number cannot be used in depends on, so the features below need the bool symbol. */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '`',
            value = {
                "Integer | 4 | 4",
                "Integer | -3 | -3",
                "Integer | '4' | 4",
                "Integer | 2.5 | 0",
                "Integer | true | 0",
                "Integer | 255, hex true | 0xFF",
                "Integer | -1, hex true | 0x0",
                "Integer | '0x1F', hex true | 0x1F",
                "String | 'red' | \"red\"",
                "String | 'two words' | \"two words\"",
                "String | 'C:\\\\dir' | \"C:\\\\\\\\dir\"",
                "String | '\"red\"' | \"red\"",
                "String | 'only if you need it' | \"only if you need it\"",
                "String | 'red if A' | \"red\" if A",
                // The value of the other feature
                "String | 'T' | T",
                "Boolean | true | y",
                "Boolean | false | n",
                "Boolean | 'y' | y"
            })
    void defaultValue(String type, String value, String expected) throws Exception {
        String kconfig = toKconfig("features\n\tRoot\n\t\toptional\n\t\t\tA\n\t\tmandatory\n\t\t\tString T\n\t\t"
                + ("Boolean".equals(type) ? "optional" : "mandatory") + "\n\t\t\t" + type + " F {default " + value
                + "}\n");
        assertTrue(symbol(kconfig, "F").contains("default " + expected), kconfig);
        // Kconfig can read the file
        KconfigModuleTest.toUvl(kconfig, new KconfigModelOneWayTransformer());
    }

    /** Bool symbols have no default value without a valid attribute. */
    @Test
    void defaultValueWithTheWrongType() throws Exception {
        String kconfig = toKconfig("features\n\tRoot\n\t\toptional\n\t\t\tF {default 7}\n");
        assertEquals(List.of("bool \"F\""), symbol(kconfig, "F"));
    }

    @Test
    void featuresBelowANumber() throws Exception {
        String kconfig = toKconfig("features\n\tRoot\n\t\tmandatory\n\t\t\tInteger N\n\t\t\t\toptional\n\t\t\t\t\tA\n");
        assertEquals(List.of("bool", "default y"), symbol(kconfig, "NCheck"));
        assertEquals(List.of("bool \"A\"", "depends on NCheck"), symbol(kconfig, "A"));
    }

    @Test
    void namesAreUnique() throws Exception {
        String kconfig = toKconfig(
                "features\n\tRoot\n\t\toptional\n\t\t\tInteger \"N-1\"\n\t\t\tN_1\n\t\t\tN_1_2Check\nconstraints\n"
                        + "\tN_1 => \"N-1\" > 5\n");
        assertEquals(List.of("int \"N-1\"", "default 0", "depends on N_1_2Check2"), symbol(kconfig, "N_1_2"));
        assertTrue(symbol(kconfig, "N_1").contains("depends on N_1_2>5"), kconfig);
    }

    /** If possible, the constraint is written at a bool symbol. */
    @ParameterizedTest
    @CsvSource(
            delimiter = '#',
            quoteCharacter = '`',
            value = {
                "A => N == 5 # depends on N=5",
                "A => N != 5 # depends on N!=5",
                "A => N > 5 # depends on N>5",
                "A => 5 > N # depends on N<=4",
                "A => N >= M # depends on M<=N",
                "A => N == M # depends on N=M",
                "A => S == 'a b' # depends on S=\"a b\"",
                "A => S != ' ' # depends on S!=\"\"",
                "A => S == T # depends on S=T",
                "A => N < 3 | N > 5 # depends on N<=2 || N>5",
                "A & N > 5 => B # depends on B || N<=5"
            })
    void constraintAtABoolSymbol(String constraint, String line) throws Exception {
        assertEquals(List.of("bool \"A\"", line), symbol(withConstraint(constraint), "A"));
    }

    @Test
    void valueSwitchesASymbolOn() throws Exception {
        assertEquals(List.of("bool \"A\" if N<=5", "default y"), symbol(withConstraint("N > 5 => A"), "A"));
        assertEquals(List.of("bool", "default y if N>5"), symbol(withConstraint("A <=> N > 5"), "A"));
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '#',
            quoteCharacter = '`',
            value = {
                "N >= 1 & N <= 10 # range 1 10",
                "N > 1 # range 2 2147483647",
                "N < 10 # range -2147483648 9",
                "N == 5 # range 5 5",
                "N <= 10 & N <= 7 # range -2147483648 7",
                "N <= 10 | N <= 7 # range -2147483648 10",
                "N > 1.5 & N < 4.5 # range 2 4"
            })
    void rangeOfANumber(String constraint, String range) throws Exception {
        assertEquals(List.of("int \"N\"", range, "default 0"), symbol(withConstraint(constraint), "N"));
    }

    /** In UVL, an attribute does not limit a value. */
    @Test
    void rangeAttributeNeedsItsConstraint() throws Exception {
        String uvl = "features\n\tRoot\n\t\tmandatory\n\t\t\tInteger N {range '1 10'}\n";
        assertEquals(List.of("int \"N\"", "default 0"), symbol(toKconfig(uvl), "N"));
        assertEquals(
                List.of("int \"N\"", "range 1 10", "default 0"),
                symbol(toKconfig(uvl + "constraints\n\tN >= 1 & N <= 10\n"), "N"));
    }

    @Test
    void rangeWithAnotherNumber() throws Exception {
        String kconfig = withConstraint("N >= M");
        assertTrue(
                symbol(kconfig, "N").contains("range M 2147483647")
                        || symbol(kconfig, "M").contains("range -2147483648 N"),
                kconfig);
    }

    /** A comparison is only met if the feature is selected. */
    @Test
    void comparisonNeedsTheFeature() throws Exception {
        String kconfig = withConstraint("O < 5");
        assertEquals(List.of("bool", "default y"), symbol(kconfig, "OCheck"));
        assertEquals(
                List.of("int \"O\"", "range -2147483648 4", "default 0", "depends on OCheck"), symbol(kconfig, "O"));
        assertEquals(
                List.of("bool \"A\"", "depends on O<=4", "depends on OCheck"),
                symbol(withConstraint("A => O < 5"), "A"));
    }

    /** No number would be valid if both features were selected. N comes last, because its prompt needs them. */
    @Test
    void limitsThatContradictEachOther() throws Exception {
        String kconfig = toKconfig("""
				features
					Root
						optional
							A
							B
						mandatory
							Integer N {visible 'A || B'}
				constraints
					A => N > 5
					B => N < 3
				""");
        assertEquals(List.of("bool \"B\"", "depends on !A"), symbol(kconfig, "B"));
        assertEquals(
                List.of("int \"N\" if A || B", "range 6 2147483647 if A", "range -2147483648 2 if B", "default 0"),
                symbol(kconfig, "N"));
    }

    @Test
    void fixedText() throws Exception {
        assertEquals(List.of("string", "default \"say \\\"hi\\\"\""), symbol(withConstraint("S == 'say \"hi\"'"), "S"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"A => N + M > 5", "A => N * 2 == 6"})
    void constraintThatKconfigCannotExpressIsLeftOut(String constraint) throws Exception {
        assertEquals(List.of("bool \"A\""), symbol(withConstraint(constraint), "A"));
    }

    /** Kconfig cannot forbid a single value, the rest of the model must not change. */
    @ParameterizedTest
    @ValueSource(strings = {"N != 5", "S != 'a'", "S == 'a' | S == 'b'", "N < 3 | N > 5"})
    void valueThatKconfigCannotForbid(String constraint) throws Exception {
        assertEquals(toKconfig(FEATURES.replace("constraints\n", "")), withConstraint(constraint));
    }
}
