package io.github.xiaotang.novartc.server.social;

import com.drew.imaging.ImageMetadataReader;
import com.drew.metadata.exif.ExifIFD0Directory;
import io.github.xiaotang.novartc.common.exception.ApplicationException;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.Semaphore;

import static io.github.xiaotang.novartc.server.social.constants.SocialMediaConstants.*;

/** 先查容器及尺寸再解码，重绘后上传；原始文件、EXIF 和嵌入缩略图都不入桶。 */
@Component
class SocialImageCodec {
    record Image(int width, int height, byte[] original, byte[] thumb) {}

    private static final int MAX_BYTES = 10 * 1024 * 1024;
    // 2500 万像素原图和旋转后的 RGB 光栅总计可超过 180 MB，限制单节点并发解码。
    private final Semaphore slots = new Semaphore(1);

    Image normalize(MultipartFile file) {
        if (file.isEmpty() || file.getSize() > MAX_BYTES) throw new ApplicationException(INPUT_SIZE);
        if (!slots.tryAcquire()) throw new ApplicationException(BUSY);
        try {
            byte[] bytes = file.getBytes();
            String format = format(bytes);
            try (var in = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
                ImageReader reader = ImageIO.getImageReadersByFormatName(format).next();
                try {
                    reader.setInput(in, false, true);
                    int w = reader.getWidth(0);
                    int h = reader.getHeight(0);
                    if (w <= 0 || h <= 0 || (long) w * h > 25_000_000 || Math.max(w, h) > 25_000) {
                        throw new ApplicationException(DIMENSION_LIMIT);
                    }
                    var metadata = ImageMetadataReader.readMetadata(new ByteArrayInputStream(bytes));
                    var exif = metadata.getFirstDirectoryOfType(ExifIFD0Directory.class);
                    Integer rotation = exif == null ? null : exif.getInteger(ExifIFD0Directory.TAG_ORIENTATION);
                    int orientation = rotation == null || rotation < 1 || rotation > 8 ? 1 : rotation;
                    BufferedImage source = reader.read(0);
                    int width = orientation >= 5 ? h : w;
                    int height = orientation >= 5 ? w : h;
                    var transform = orientation(orientation, w, h);
                    byte[] original = encode(source, transform, width, height, 1.0);
                    if (original.length > MAX_BYTES) throw new ApplicationException(OUTPUT_SIZE);
                    byte[] thumb = encode(source, transform, width, height, Math.min(1.0, 480.0 / Math.max(w, h)));
                    return new Image(width, height, original, thumb);
                } finally {
                    reader.dispose();
                }
            }
        } catch (ApplicationException e) {
            throw e;
        } catch (Exception e) {
            throw new ApplicationException(DECODING_ERROR);
        } finally {
            slots.release();
        }
    }

    private String format(byte[] bytes) {
        if (bytes.length < 12) throw new ApplicationException(TRUNCATED_IMAGE);
        ByteBuffer data = ByteBuffer.wrap(bytes);
        if ((data.getInt(0) >>> 8) == 0xffd8ff) return JPEG;
        boolean png = data.getLong(0) == 0x89504e470d0a1a0aL;
        if (!png && (data.getInt(0) != 0x52494646 || data.getInt(8) != 0x57454250)) {
            throw new ApplicationException(UNSUPPORTED_FORMAT);
        }
        // 遍历真正的 PNG/RIFF 块头，不在压缩像素中搜索签名，避免误判。
        for (int offset = png ? 8 : 12; offset + 8 <= bytes.length; ) {
            int type = data.order(ByteOrder.BIG_ENDIAN).getInt(offset + (png ? 4 : 0));
            int size = png ? data.getInt(offset) : data.order(ByteOrder.LITTLE_ENDIAN).getInt(offset + 4);
            if (size < 0 || size > bytes.length - offset - (png ? 12 : 8)) throw new ApplicationException(TRUNCATED_IMAGE);
            if (png ? type == 0x6163544c : type == 0x414e494d || type == 0x414e4d46
                    || (type == 0x56503858 && size > 0 && (bytes[offset + 8] & 2) != 0)) {
                throw new ApplicationException(ANIMATED_IMAGE);
            }
            offset += size + (png ? 12 : 8 + (size & 1));
        }
        return png ? PNG : WEBP;
    }

    private AffineTransform orientation(int value, int w, int h) {
        return switch (value) {
            case 2 -> new AffineTransform(-1, 0, 0, 1, w, 0);
            case 3 -> new AffineTransform(-1, 0, 0, -1, w, h);
            case 4 -> new AffineTransform(1, 0, 0, -1, 0, h);
            case 5 -> new AffineTransform(0, 1, 1, 0, 0, 0);
            case 6 -> new AffineTransform(0, 1, -1, 0, h, 0);
            case 7 -> new AffineTransform(0, -1, -1, 0, h, w);
            case 8 -> new AffineTransform(0, -1, 1, 0, 0, w);
            default -> new AffineTransform();
        };
    }

    private byte[] encode(BufferedImage source, AffineTransform transform, int width, int height, double scale) throws IOException {
        int w = Math.max(1, (int) Math.round(width * scale));
        int h = Math.max(1, (int) Math.round(height * scale));
        BufferedImage result = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = result.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, w, h);
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            graphics.scale((double) w / width, (double) h / height);
            graphics.drawImage(source, transform, null);
        } finally {
            graphics.dispose();
        }
        var bytes = new ByteArrayOutputStream();
        try (var out = new MemoryCacheImageOutputStream(bytes)) {
            if (!ImageIO.write(result, JPEG, out)) throw new IOException(MISSING_ENCODER);
        }
        return bytes.toByteArray();
    }
}
