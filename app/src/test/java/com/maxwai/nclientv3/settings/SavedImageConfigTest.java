package com.maxwai.nclientv3.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SavedImageConfigTest {

    @Test
    public void defaultsToPublicGalleryOnAndroid10PlusAndPrivateBelow() {
        assertEquals(SavedImageConfig.Destination.PUBLIC_GALLERY, SavedImageConfig.defaultDestinationForApi(29));
        assertEquals(SavedImageConfig.Destination.PUBLIC_GALLERY, SavedImageConfig.defaultDestinationForApi(36));
        assertEquals(SavedImageConfig.Destination.APP_PRIVATE, SavedImageConfig.defaultDestinationForApi(28));
        assertEquals(SavedImageConfig.Destination.APP_PRIVATE, SavedImageConfig.defaultDestinationForApi(26));
    }

    @Test
    public void parsesAndResolvesSafFallbackCleanly() {
        assertEquals(SavedImageConfig.Destination.PUBLIC_GALLERY, SavedImageConfig.parseDestination("public_gallery", 28));
        assertEquals(SavedImageConfig.Destination.CUSTOM_SAF, SavedImageConfig.parseDestination("custom_saf", 34));
        assertEquals(SavedImageConfig.Destination.APP_PRIVATE, SavedImageConfig.parseDestination("app_private", 34));
        assertEquals(SavedImageConfig.Destination.PUBLIC_GALLERY, SavedImageConfig.parseDestination("unknown", 34));

        assertEquals(
            SavedImageConfig.Destination.PUBLIC_GALLERY,
            SavedImageConfig.resolveEffectiveDestination(SavedImageConfig.Destination.CUSTOM_SAF, null, 34)
        );
        assertEquals(
            SavedImageConfig.Destination.PUBLIC_GALLERY,
            SavedImageConfig.resolveEffectiveDestination(SavedImageConfig.Destination.CUSTOM_SAF, "   ", 34)
        );
        assertEquals(
            SavedImageConfig.Destination.CUSTOM_SAF,
            SavedImageConfig.resolveEffectiveDestination(
                SavedImageConfig.Destination.CUSTOM_SAF,
                "content://com.android.externalstorage.documents/tree/primary%3APictures%2FManga",
                34
            )
        );
    }

    @Test
    public void mapsExtensionsAndMimeTypesAccurately() {
        assertEquals("jpg", SavedImageConfig.normalizeExtension("001.JPG"));
        assertEquals("jpeg", SavedImageConfig.normalizeExtension("page.jpeg"));
        assertEquals("png", SavedImageConfig.normalizeExtension("012.png"));
        assertEquals("webp", SavedImageConfig.normalizeExtension("004.webp"));
        assertEquals("gif", SavedImageConfig.normalizeExtension("anim.GIF"));
        assertEquals("jpg", SavedImageConfig.normalizeExtension("noext"));
        assertEquals("jpg", SavedImageConfig.normalizeExtension(null));

        assertEquals("image/jpeg", SavedImageConfig.mimeTypeForExtension("jpg"));
        assertEquals("image/jpeg", SavedImageConfig.mimeTypeForExtension("jpeg"));
        assertEquals("image/png", SavedImageConfig.mimeTypeForExtension("png"));
        assertEquals("image/webp", SavedImageConfig.mimeTypeForExtension("webp"));
        assertEquals("image/gif", SavedImageConfig.mimeTypeForExtension("gif"));
        assertEquals("image/jpeg", SavedImageConfig.mimeTypeForExtension("bin"));

        assertEquals("12345-7.webp", SavedImageConfig.buildFileName("12345-7", "WEBP"));
    }

    @Test
    public void permissionRequirementsSkipLegacyStoragePromptOnAndroid10Plus() {
        assertFalse(SavedImageConfig.requiresLegacyWritePermission(SavedImageConfig.Destination.PUBLIC_GALLERY, 29));
        assertFalse(SavedImageConfig.requiresLegacyWritePermission(SavedImageConfig.Destination.CUSTOM_SAF, 29));
        assertFalse(SavedImageConfig.requiresLegacyWritePermission(SavedImageConfig.Destination.APP_PRIVATE, 35));

        assertFalse(SavedImageConfig.requiresLegacyWritePermission(SavedImageConfig.Destination.CUSTOM_SAF, 28));
        assertTrue(SavedImageConfig.requiresLegacyWritePermission(SavedImageConfig.Destination.PUBLIC_GALLERY, 28));
        assertTrue(SavedImageConfig.requiresLegacyWritePermission(SavedImageConfig.Destination.APP_PRIVATE, 28));
    }

    @Test
    public void extractsHumanReadableLabelFromSafTreeUri() {
        assertEquals(
            "Pictures/MetaPages",
            SavedImageConfig.extractDisplayLabelFromTreeUri(
                "content://com.android.externalstorage.documents/tree/primary%3APictures%2FMetaPages"
            )
        );
        assertEquals(
            "Custom folder",
            SavedImageConfig.extractDisplayLabelFromTreeUri(null)
        );
    }
}
