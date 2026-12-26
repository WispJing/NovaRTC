package io.github.xiaotang.novartc.server.social.constants;

/** 朋友圈媒体的接口、存储协议、业务状态、MyBatis 查询与提示语。 */
public final class SocialMediaConstants {
    private SocialMediaConstants() {}

    public static final int MAX_POST_IMAGES = 9;
    public static final int MAX_PENDING_IMAGES = 90;

    public static final String UPLOAD_ROUTE = "/media/upload";
    public static final String READ_ROUTE = "/media/{id}";
    public static final String GET_COVER_ROUTE = "/cover/get";
    public static final String SET_COVER_ROUTE = "/cover/set";
    public static final String FILE = "file";
    public static final String VARIANT = "variant";
    public static final String ORIGINAL = "original";
    public static final String THUMB = "thumb";

    public static final String UPLOADING = "UPLOADING";
    public static final String READY = "READY";
    public static final String BOUND = "BOUND";
    public static final String COVER = "COVER";
    public static final String PURGING = "PURGING";

    private static final String NS = "io.github.xiaotang.novartc.server.social.SocialMediaQueries.";
    public static final String LOCK_OWNER = NS + "lockOwner";
    public static final String COUNT_PENDING = NS + "countPending";
    public static final String REGISTER = NS + "register";
    public static final String FINISH_UPLOAD = NS + "finishUpload";
    public static final String CLAIM = NS + "claim";
    public static final String LOCK_COVER = NS + "lockCover";
    public static final String RETIRE_COVER = NS + "retireCover";
    public static final String CHANGE_COVER = NS + "changeCover";
    public static final String CREATE_COVER = NS + "createCover";
    public static final String READ_COVER = NS + "readCover";
    public static final String READ_MEDIA = NS + "readMedia";
    public static final String READ_EVIDENCE = NS + "readEvidence";
    public static final String MARK_EXPIRED = NS + "markExpired";
    public static final String MARK_DELETED = NS + "markDeleted";
    public static final String PURGE_BATCH = NS + "purgeBatch";
    public static final String DELETE_PURGED = NS + "deletePurged";

    public static final String ID = "id";
    public static final String OWNER = "ownerId";
    public static final String POST_ID = "postId";
    public static final String OBJECT_KEY = "objectKey";
    public static final String THUMB_KEY = "thumbKey";
    public static final String WIDTH = "width";
    public static final String HEIGHT = "height";
    public static final String BYTES = "bytes";
    public static final String STATE = "state";
    public static final String POSITION = "position";
    public static final String RETENTION_DAYS = "retentionDays";

    public static final String BUCKET_CONFIG = "${novartc.social.media.bucket:}";
    public static final String RETENTION_CONFIG = "${novartc.social.media.deleted-retention-days:0}";
    public static final String BUCKET_SUFFIX = "-social-private";
    public static final String MISSING_BUCKET = "NoSuchBucket";
    public static final String OWNED_BUCKET = "BucketAlreadyOwnedByYou";
    public static final String MISSING_POLICY = "NoSuchBucketPolicy";
    public static final String ORIGINAL_PATH = "/original.jpg";
    public static final String THUMB_PATH = "/thumb.jpg";
    public static final String OBJECT_PATTERN = "[0-9a-f]{32}(/thumb|/original)\\.jpg";
    public static final String CACHE_POLICY = "private, no-store";
    public static final String CONTENT_OPTIONS = "X-Content-Type-Options";
    public static final String NO_SNIFF = "nosniff";
    public static final String JPEG = "JPEG";
    public static final String PNG = "PNG";
    public static final String WEBP = "WebP";

    public static final String CLEANUP_NAME = "朋友圈图片回收";
    public static final String CLEANUP_REMARK = "回收过期临时图片、旧封面和已过保留期的已删动态图片";
    public static final String CLEANUP_LOCK = "social:cleanup:media";
    public static final String INVALID_BUCKET = "朋友圈私有桶不可与公共文件桶相同";
    public static final String INVALID_POLICY = "朋友圈私有桶存在额外策略";
    public static final String INVALID_KEY = "无效的朋友圈对象键";
    public static final String STORAGE_LOG = "朋友圈私有对象存储异常：{}";
    public static final String STORAGE_ERROR = "图片存储暂不可用，请稍后重试";
    public static final String PENDING_LIMIT = "未使用的图片过多，请稍后再上传";
    public static final String IMAGE_EXPIRED = "图片已失效，请重新上传";
    public static final String IMAGE_LIMIT = "最多上传 " + MAX_POST_IMAGES + " 张图片";
    public static final String IMAGE_DUPLICATE = "不能重复绑定图片";
    public static final String IMAGE_UNAVAILABLE = "图片不可用，请重新上传";
    public static final String INPUT_SIZE = "请选择 10 MB 以内的图片";
    public static final String BUSY = "图片处理中，请稍后重试";
    public static final String DIMENSION_LIMIT = "图片尺寸超过限制";
    public static final String OUTPUT_SIZE = "图片转换后超过 10 MB，请缩小后重试";
    public static final String DECODING_ERROR = "无法解码图片，请选择有效的静态 JPEG、PNG 或 WebP";
    public static final String TRUNCATED_IMAGE = "图片文件不完整";
    public static final String UNSUPPORTED_FORMAT = "仅支持 JPEG、PNG 和 WebP 图片";
    public static final String ANIMATED_IMAGE = "暂不支持动态图片";
    public static final String MISSING_ENCODER = "缺少 JPEG 编码器";
}
