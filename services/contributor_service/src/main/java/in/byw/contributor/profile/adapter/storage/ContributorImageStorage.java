package in.byw.contributor.profile.adapter.storage;

import in.byw.contributor.profile.application.PublicPictureService;
import in.byw.contributor.profile.application.PublicProfile;
import in.byw.contributor.application.ContributorFailure;
import in.byw.contributor.profile.application.ProfileImages;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Iterator;
import java.util.UUID;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("sandbox")
class ContributorImageStorage implements ProfileImages, PublicPictureService.Storage {
    private static final Logger logger = LoggerFactory.getLogger(ContributorImageStorage.class);
    private static final long MAX_BYTES = 5L * 1024 * 1024;
    private final Path imageDirectory;

    ContributorImageStorage(@Value("${byw.contributor.image-directory:/var/lib/byw/contributor-images}") String directory) {
        this.imageDirectory = Path.of(directory).toAbsolutePath().normalize();
    }

    @Override
    public String store(byte[] bytes) {
        logger.atDebug().addKeyValue("layer", "storage").addKeyValue("operation", "store")
                .addKeyValue("step", "checking_size").log("contributor_step");
        if (bytes.length > MAX_BYTES) {
            logger.atDebug().addKeyValue("layer", "storage").addKeyValue("operation", "store")
                    .addKeyValue("step", "rejected").addKeyValue("reason", "picture_too_large")
                    .log("contributor_input_rejected");
            throw new ContributorFailure.InvalidInput();
        }
        Path temporary = null;
        Path destination = imageDirectory.resolve(UUID.randomUUID() + ".webp");
        BufferedImage decoded;
        try {
            logger.atDebug().addKeyValue("layer", "storage").addKeyValue("operation", "store")
                    .addKeyValue("step", "decoding_image").log("contributor_step");
            decoded = decode(bytes);
        } catch (IOException | RuntimeException invalidImage) {
            logger.atDebug().addKeyValue("layer", "storage").addKeyValue("operation", "store")
                    .addKeyValue("step", "rejected").addKeyValue("reason", "image_decode_failed")
                    .log("contributor_input_rejected");
            throw new ContributorFailure.InvalidInput();
        }
        try {
            logger.atDebug().addKeyValue("layer", "storage").addKeyValue("operation", "store")
                    .addKeyValue("step", "resizing_image").log("contributor_step");
            BufferedImage resized = resize(decoded);
            logger.atDebug().addKeyValue("layer", "storage").addKeyValue("operation", "store")
                    .addKeyValue("step", "preparing_directory").log("contributor_step");
            Files.createDirectories(imageDirectory);
            logger.atDebug().addKeyValue("layer", "storage").addKeyValue("operation", "store")
                    .addKeyValue("step", "creating_temporary_file").log("contributor_step");
            temporary = Files.createTempFile(imageDirectory, ".profile-", ".tmp");
            try (ImageOutputStream output = ImageIO.createImageOutputStream(temporary.toFile())) {
                Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("webp");
                if (!writers.hasNext()) throw new IOException("WebP writer unavailable");
                ImageWriter writer = writers.next();
                try {
                    writer.setOutput(output);
                    logger.atDebug().addKeyValue("layer", "storage").addKeyValue("operation", "store")
                            .addKeyValue("step", "encoding_webp").log("contributor_step");
                    writer.write(resized);
                } finally {
                    writer.dispose();
                }
            }
            logger.atDebug().addKeyValue("layer", "storage").addKeyValue("operation", "store")
                    .addKeyValue("step", "publishing_image").log("contributor_step");
            Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE);
            logger.atInfo().addKeyValue("layer", "storage").addKeyValue("operation", "store")
                    .addKeyValue("step", "image_stored").log("contributor_step");
            return destination.getFileName().toString();
        } catch (IOException | RuntimeException storageFailure) {
            logger.atDebug().addKeyValue("layer", "storage").addKeyValue("operation", "store")
                    .addKeyValue("step", "cleaning_failed_write").log("contributor_step");
            deleteQuietly(temporary);
            deleteQuietly(destination);
            throw new IllegalStateException("Could not store profile picture");
        }
    }

    private static BufferedImage decode(byte[] bytes) throws IOException {
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            if (input == null) throw new IOException("Invalid image");
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new IOException("Unsupported image");
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                String format = reader.getFormatName().toLowerCase(java.util.Locale.ROOT);
                if (!format.equals("jpeg") && !format.equals("jpg") && !format.equals("png") && !format.equals("webp")) {
                    throw new IOException("Unsupported image format");
                }
                logger.atDebug().addKeyValue("layer", "storage").addKeyValue("operation", "decode")
                        .addKeyValue("step", "checking_dimensions").log("contributor_step");
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width < 1 || height < 1 || (long) width * height > 25_000_000L) {
                    throw new IOException("Image dimensions exceed limit");
                }
                logger.atDebug().addKeyValue("layer", "storage").addKeyValue("operation", "decode")
                        .addKeyValue("step", "reading_pixels").log("contributor_step");
                BufferedImage image = reader.read(0);
                if (image == null) throw new IOException("Invalid image data");
                return image;
            } finally {
                reader.dispose();
            }
        }
    }

    private static BufferedImage resize(BufferedImage source) {
        double scale = Math.min(1d, 512d / Math.max(source.getWidth(), source.getHeight()));
        int width = Math.max(1, (int) Math.round(source.getWidth() * scale));
        int height = Math.max(1, (int) Math.round(source.getHeight() * scale));
        BufferedImage target = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = target.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            graphics.drawImage(source, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }
        return target;
    }

    static void deleteQuietly(Path path) {
        if (path == null) return;
        try {
            boolean deleted = Files.deleteIfExists(path);
            logger.atDebug().addKeyValue("layer", "storage").addKeyValue("operation", "deleteQuietly")
                    .addKeyValue("step", "finished").addKeyValue("deleted", deleted).log("profile_image_cleanup");
        } catch (IOException ignored) {
            logger.atWarn().addKeyValue("layer", "storage").addKeyValue("operation", "deleteQuietly")
                    .addKeyValue("step", "failed").log("profile_image_cleanup_failed");
        }
    }

    @Override
    public void discard(String key) {
        if (!key.matches("[0-9a-f-]{36}\\.webp")) throw new IllegalArgumentException("Invalid image key");
        logger.atDebug().addKeyValue("layer", "storage").addKeyValue("operation", "discard")
                .addKeyValue("step", "discarding_rollback_image").log("contributor_step");
        deleteQuietly(imageDirectory.resolve(key));
    }

    @Override
    public java.util.Optional<byte[]> readPicture(String key) throws IOException {
        if (!PublicProfile.validPictureKey(key)) return java.util.Optional.empty();
        logger.atDebug().addKeyValue("operation", "publicPicture").log("reading_public_picture");
        Path file = imageDirectory.resolve(key);
        if (!Files.isRegularFile(file, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return java.util.Optional.empty();
        try (var input = Files.newInputStream(file, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes((int) MAX_BYTES + 1);
            if (bytes.length < 12 || bytes.length > MAX_BYTES ||
                    !new String(bytes, 0, 4, java.nio.charset.StandardCharsets.US_ASCII).equals("RIFF") ||
                    !new String(bytes, 8, 4, java.nio.charset.StandardCharsets.US_ASCII).equals("WEBP")) {
                return java.util.Optional.empty();
            }
            return java.util.Optional.of(bytes);
        } catch (java.nio.file.NoSuchFileException removed) {
            return java.util.Optional.empty();
        }
    }
}
