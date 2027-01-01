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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Removes everything from a Kconfig file that the grammar does not need: help
 * texts, comments and white space at the end of a line. Paths get quotes. The
 * number of lines stays the same, so that error messages show the right line.
 */
final class KconfigPreprocessor {

    private static final Pattern HELP = Pattern.compile("(-+\\s*)?help(\\s*-+)?");
    private static final Pattern SOURCE_WITHOUT_QUOTES = Pattern.compile("^(\\s*source\\s+)([^\"'\\s]+)");
    private static final Pattern METADATA = Pattern.compile("\\s*#\\s*travart:(.*)");
    private static final int TAB_WIDTH = 8;

    private KconfigPreprocessor() {}

    static String prepare(String text) {
        return prepare(text, new HashMap<>());
    }

    /** @param metadata is filled with the texts of all comments with metadata, for the line of the next statement */
    static String prepare(String text, Map<Integer, List<String>> metadata) {
        int number = 0;
        List<String> open = new ArrayList<>();
        StringBuilder result = new StringBuilder();
        boolean inHelp = false;
        int helpIndent = 0;
        for (String line : joinContinuedLines(text.replace("\r\n", "\n")).split("\n", -1)) {
            if (inHelp && !line.isBlank()) {
                // The first line of a help text sets its indentation
                helpIndent = helpIndent == 0 ? indentOf(line) : helpIndent;
                inHelp = helpIndent > 0 && indentOf(line) >= helpIndent;
            }
            number++;
            Matcher comment = METADATA.matcher(line);
            if (!inHelp && comment.matches()) {
                open.add(comment.group(1).strip());
            } else if (!inHelp && !open.isEmpty() && !removeComment(line).isBlank()) {
                metadata.put(number, open);
                open = new ArrayList<>();
            }
            if (!inHelp) {
                String content = removeComment(line).stripTrailing();
                if (HELP.matcher(content.strip()).matches()) {
                    inHelp = true;
                    helpIndent = 0;
                } else {
                    // A path can contain characters that are not allowed in a name
                    result.append(SOURCE_WITHOUT_QUOTES.matcher(content).replaceFirst("$1\"$2\""));
                }
            }
            result.append('\n');
        }
        return result.toString();
    }

    /** Joins lines that end with a backslash. The line breaks follow afterwards. */
    private static String joinContinuedLines(String text) {
        StringBuilder result = new StringBuilder();
        int joined = 0;
        for (String line : text.split("\n", -1)) {
            if (line.endsWith("\\")) {
                result.append(line, 0, line.length() - 1).append(' ');
                joined++;
            } else {
                result.append(line).append("\n".repeat(joined + 1));
                joined = 0;
            }
        }
        return result.toString();
    }

    private static String removeComment(String line) {
        char quote = 0;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quote != 0) {
                if (c == '\\') {
                    i++;
                } else if (c == quote) {
                    quote = 0;
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '#') {
                return line.substring(0, i);
            }
        }
        return line;
    }

    private static int indentOf(String line) {
        int indent = 0;
        for (char c : line.toCharArray()) {
            if (c == '\t') {
                indent += TAB_WIDTH - indent % TAB_WIDTH;
            } else if (c == ' ') {
                indent++;
            } else {
                break;
            }
        }
        return indent;
    }
}
