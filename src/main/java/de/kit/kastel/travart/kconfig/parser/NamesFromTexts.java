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
package de.kit.kastel.travart.kconfig.parser;

import de.kit.kastel.travart.kconfig.transformation.roundtrip.KconfigModelTwoWayGraphTransformer;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;
import org.antlr.runtime.tree.Tree;

/**
 * Menus have no name in Kconfig, and most choices do not have one either. They
 * get their text as name.
 */
final class NamesFromTexts {

    /** UVL does not allow these characters in a name. */
    private static final Pattern INVALID_CHARACTER = Pattern.compile("[\".\r\n]");

    private static final String REPLACEMENT = "_";

    private final Set<String> used = new HashSet<>(Set.of(KconfigModelTwoWayGraphTransformer.ROOT_NODE_NAME));

    /** @param file the syntax tree of the file, because a symbol can be defined after the menu or choice */
    NamesFromTexts(final Tree file) {
        addSymbols(file);
    }

    private void addSymbols(Tree tree) {
        for (int i = 0; i < tree.getChildCount(); i++) {
            Tree child = tree.getChild(i);
            if (child.getType() == LKCParser.WORD && !isText(tree)) {
                used.add(child.getText());
            }
            addSymbols(child);
        }
    }

    /** A text can be written without quotes. */
    private static boolean isText(Tree option) {
        return switch (option.getType()) {
            case LKCParser.MAINMENU,
                    LKCParser.MENU,
                    LKCParser.COMMENT,
                    LKCParser.PROMPT,
                    LKCParser.BOOL,
                    LKCParser.BOOLEAN,
                    LKCParser.TRISTATE -> true;
            default -> false;
        };
    }

    /** Returns the text if it can be used as a name, otherwise a similar name. No name is returned twice. */
    String create(final String text) {
        String base = INVALID_CHARACTER.matcher(text).replaceAll(REPLACEMENT);
        String result = base;
        for (int i = 2; !used.add(result); i++) {
            result = base + REPLACEMENT + i;
        }
        return result;
    }
}
