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

import at.jku.cps.travart.core.io.UVLDeserializer;
import at.jku.cps.travart.core.io.UVLSerializer;
import de.kit.kastel.travart.kconfig.io.KconfigFormat;
import de.kit.kastel.travart.kconfig.io.KconfigModelDeserializer;
import de.kit.kastel.travart.kconfig.transformation.oneway.KconfigModelOneWayTransformer;
import de.vill.model.FeatureModel;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Checks that a transformed Kconfig file still allows exactly the same
 * configurations. The disabled tests show the known defects, see the numbers in
 * the pull request plan. Enable a test when its defect is fixed.
 */
class KconfigToUvlSemanticsTest {

    private static final Pattern SYMBOL = Pattern.compile("(?m)^\\s*config (\\w+)");

    private static void assertSameConfigurations(String kconfig) throws Exception {
        var model = new KconfigModelDeserializer().deserialize(kconfig, KconfigFormat.getInstance());
        FeatureModel transformed = new KconfigModelOneWayTransformer().transform(model);
        String uvl = new UVLSerializer().serialize(transformed);
        FeatureModel reread = new UVLDeserializer().deserialize(uvl, UVLSerializer.UVL_FORMAT);

        Set<String> symbols = SYMBOL.matcher(kconfig)
                .results()
                .map((MatchResult r) -> r.group(1))
                .collect(Collectors.toSet());
        Set<Set<String>> actual = UvlConfigurations.of(reread).stream()
                .map(c -> {
                    Set<String> onlySymbols = new TreeSet<>(c);
                    onlySymbols.retainAll(symbols);
                    return onlySymbols;
                })
                .collect(Collectors.toSet());
        assertEquals(sorted(KconfigConfigurations.of(kconfig)), sorted(actual), () -> kconfig + "\n" + uvl);
    }

    private static String sorted(Set<Set<String>> configurations) {
        return configurations.stream().map(Object::toString).sorted().collect(Collectors.joining("\n"));
    }

    @Test
    void onlyOneSymbolInTheFile() throws Exception {
        assertSameConfigurations("""
				config A
					bool "A"

				""");
    }

    @Test
    void onlyOneMenuInTheFile() throws Exception {
        assertSameConfigurations("""
				menu "M"

				config A
					bool "A"

				endmenu

				""");
    }

    @Test
    void independentSymbols() throws Exception {
        assertSameConfigurations("""
				config A
					bool "A"

				config B
					bool "B"

				""");
    }

    @Test
    void select() throws Exception {
        assertSameConfigurations("""
				config A
					bool "A"

				config B
					bool "B"
					select A

				""");
    }

    @Test
    void choiceWithDependsOn() throws Exception {
        assertSameConfigurations("""
				config P
					bool "P"

				choice CH
					bool "CH"
					depends on P

					config X
						bool "X"

					config Y
						bool "Y"

				endchoice

				""");
    }

    @Test
    void symbolWithoutPromptIsOnlySelected() throws Exception {
        assertSameConfigurations("""
				config A
					bool

				config B
					bool "B"
					select A

				""");
    }

    @Test
    void symbolWithoutPromptUsesDefault() throws Exception {
        assertSameConfigurations("""
				config A
					bool
					default y

				config B
					bool "B"

				""");
    }

    @Test
    void dependsOnChain() throws Exception {
        assertSameConfigurations("""
				config C
					bool "C"
					depends on B

				config B
					bool "B"
					depends on A

				config A
					bool "A"

				""");
    }

    @Test
    void symbolAndChoiceDependOnTheSameSymbol() throws Exception {
        assertSameConfigurations("""
				config P
					bool "P"

				config A
					bool "A"
					depends on P

				choice CH
					bool "CH"
					depends on P

					config X
						bool "X"

					config Y
						bool "Y"

				endchoice

				""");
    }

    @Test
    void symbolAndMenuDependOnTheSameSymbol() throws Exception {
        assertSameConfigurations("""
				config P
					bool "P"

				config A
					bool "A"
					depends on P

				menu "M"
					depends on P

				config B
					bool "B"

				endmenu

				""");
    }

    @Test
    void dependsOn() throws Exception {
        assertSameConfigurations("""
				config B
					bool "B"

				config A
					bool "A"
					depends on B

				""");
    }

    @Test
    void severalDependsOn() throws Exception {
        assertSameConfigurations("""
				config B
					bool "B"

				config C
					bool "C"

				config A
					bool "A"
					depends on B
					depends on C

				""");
    }

    @Test
    void choiceAndMenuWithSeveralDependsOn() throws Exception {
        assertSameConfigurations("""
				config B
					bool "B"

				config C
					bool "C"

				choice CH
					bool "CH"
					depends on B
					depends on C
					optional

					config X
						bool "X"

					config Y
						bool "Y"

				endchoice

				menu "M"
					depends on C
					depends on B

				config A
					bool "A"

				endmenu

				""");
    }

    @Test
    void ifBlock() throws Exception {
        assertSameConfigurations("""
				config B
					bool "B"

				if B

				config A
					bool "A"

				endif

				""");
    }

    @Test
    void selectWithCondition() throws Exception {
        assertSameConfigurations("""
				config A
					bool "A"

				config C
					bool "C"

				config B
					bool "B"
					select A if C

				""");
    }

    /** The other formulas must not change which symbol is selected. */
    @Test
    void selectOfHiddenSymbolWithCondition() throws Exception {
        assertSameConfigurations("""
				config A
					bool

				config C
					bool "C"

				config D
					bool "D"
					depends on A || C

				config B
					bool "B"
					select A if !C

				""");
    }

    @Test
    void promptWithCondition() throws Exception {
        assertSameConfigurations("""
				config C
					bool "C"

				config A
					bool "A" if C

				""");
    }

    @Test
    void optionalChoice() throws Exception {
        assertSameConfigurations("""
				config P
					bool "P"

				choice CH
					bool "CH"
					depends on P
					optional

					config X
						bool "X"

					config Y
						bool "Y"

				endchoice

				""");
    }

    @Test
    void not() throws Exception {
        assertSameConfigurations("""
				config B
					bool "B"

				config A
					bool "A"
					depends on !B

				""");
    }

    @Test
    void and() throws Exception {
        assertSameConfigurations("""
				config B
					bool "B"

				config C
					bool "C"

				config A
					bool "A"
					depends on B && C

				""");
    }

    @Test
    void or() throws Exception {
        assertSameConfigurations("""
				config B
					bool "B"

				config C
					bool "C"

				config A
					bool "A"
					depends on B || C

				""");
    }

    @Test
    void choiceNeedsOneSelection() throws Exception {
        assertSameConfigurations("""
				choice CH
					bool "CH"

					config X
						bool "X"

					config Y
						bool "Y"

				endchoice

				""");
    }

    @Test
    void menuWithoutDependsOn() throws Exception {
        assertSameConfigurations("""
				menu "M"

				config A
					bool "A"

				endmenu

				config B
					bool "B"

				""");
    }

    @Test
    void menuWithDependsOn() throws Exception {
        assertSameConfigurations("""
				config P
					bool "P"

				menu "M"
					depends on P

				config A
					bool "A"

				endmenu

				""");
    }

    @Test
    void typeWithDefault() throws Exception {
        assertSameConfigurations("""
				config A
					def_bool y

				config B
					bool "B"

				""");
    }
}
