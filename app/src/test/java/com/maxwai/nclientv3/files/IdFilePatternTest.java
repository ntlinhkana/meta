package com.maxwai.nclientv3.files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.maxwai.nclientv3.async.downloader.GalleryDownloaderV2;

import org.junit.Test;

import java.util.regex.Matcher;

/**
 * Pure-JVM tests for legacy 1-6 digit and future 7+ digit gallery ID marker files (.<id>).
 */
public class IdFilePatternTest {

    @Test
    public void matchesLegacyOneToSixDigitIdFiles() {
        String[] legacy = {".1", ".42", ".1234", ".426454", ".999999"};
        for (String name : legacy) {
            Matcher folderMatcher = GalleryFolder.IDFILE_PATTERN.matcher(name);
            assertTrue("GalleryFolder should match " + name, folderMatcher.matches());
            assertEquals(name.substring(1), folderMatcher.group(1));
            assertTrue("GalleryDownloaderV2 should match " + name,
                GalleryDownloaderV2.ID_FILE.matcher(name).matches());
        }
    }

    @Test
    public void matchesSevenAndEightDigitIdFiles() {
        String[] modern = {".1000000", ".1234567", ".42000000"};
        for (String name : modern) {
            Matcher folderMatcher = GalleryFolder.IDFILE_PATTERN.matcher(name);
            assertTrue("GalleryFolder should match " + name, folderMatcher.matches());
            assertEquals(name.substring(1), folderMatcher.group(1));
            assertTrue("GalleryDownloaderV2 should match " + name,
                GalleryDownloaderV2.ID_FILE.matcher(name).matches());
        }
    }

    @Test
    public void rejectsNonIdFiles() {
        String[] invalid = {".nomedia", "001.jpg", ".123abc", ".", "123456", ".12.34", ""};
        for (String name : invalid) {
            assertFalse("GalleryFolder should reject " + name,
                GalleryFolder.IDFILE_PATTERN.matcher(name).matches());
            assertFalse("GalleryDownloaderV2 should reject " + name,
                GalleryDownloaderV2.ID_FILE.matcher(name).matches());
        }
    }
}
