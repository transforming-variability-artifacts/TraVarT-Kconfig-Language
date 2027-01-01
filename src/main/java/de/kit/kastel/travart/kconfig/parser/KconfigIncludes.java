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

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.regex.Pattern;
import org.antlr.runtime.tree.CommonTree;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Reads the files that a <code>source</code> line includes. Their paths do not
 * start at the including file, but at the top folder of the source code. For
 * <code>arch/i386/Kconfig</code>, this is not the folder of the main file.
 */
final class KconfigIncludes {

    private static final Logger LOGGER = LogManager.getLogger();

    private static final Pattern SOURCE = Pattern.compile("^\\s*source\\s+[\"'](.+)[\"']", Pattern.MULTILINE);

    /** Null if there is only a text. */
    private final Path baseFolder;
    /** The files that are being read, the main file is not a part of it. */
    private final Deque<Path> open = new ArrayDeque<>();

    /**
     * @param mainFile null if there is only a text and no file
     * @param text     the prepared content of the main file
     */
    KconfigIncludes(Path mainFile, String text) {
        this.baseFolder = mainFile == null
                ? null
                : findBaseFolder(mainFile.toAbsolutePath().normalize(), text);
        if (mainFile != null) {
            open.push(mainFile.toAbsolutePath().normalize());
        }
    }

    /**
     * Starts at the folder of the main file and searches upwards. The nearest folder
     * that contains most of the included files is used.
     */
    private static Path findBaseFolder(Path mainFile, String text) {
        List<String> paths = SOURCE.matcher(text).results().map(r -> r.group(1)).toList();
        Path result = mainFile.getParent();
        long most = 0;
        for (Path folder = result; folder != null; folder = folder.getParent()) {
            Path current = folder;
            long found = paths.stream()
                    .filter(p -> Files.isRegularFile(current.resolve(p)))
                    .count();
            if (found > most) {
                most = found;
                result = folder;
            }
        }
        return result;
    }

    /**
     * Reads an included file.
     *
     * @return the syntax tree, or null if the file is empty or if there is no folder
     */
    CommonTree read(String path, int line) {
        if (baseFolder == null) {
            LOGGER.warn(
                    "The model is only a text, so the file {} of the source statement in line {} is left out",
                    path,
                    line);
            return null;
        }
        Path file = baseFolder.resolve(path).normalize();
        try {
            if (!Files.isRegularFile(file)) {
                throw new IOException("The file " + path + " of the source statement in line " + line + " of "
                        + open.peek() + " does not exist in " + baseFolder);
            }
            if (open.contains(file)) {
                throw new IOException("The file " + path + " includes itself, see line " + line + " of " + open.peek());
            }
            open.push(file);
            CommonTree result = KconfigParserDispatcher.parse(KconfigPreprocessor.prepare(readText(file)), path, this);
            open.pop();
            return result;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Old files are often not UTF-8. */
    static String readText(Path file) throws IOException {
        try {
            return Files.readString(file);
        } catch (CharacterCodingException e) {
            return Files.readString(file, StandardCharsets.ISO_8859_1);
        }
    }
}
