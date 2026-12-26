package io.github.xiaotang.novartc.server.mapper;

import org.apache.ibatis.annotations.Param;

import java.util.List;

import static io.github.xiaotang.novartc.server.social.constants.SocialMediaConstants.*;

/**
 * 动态图片上传、绑定、授权及回收。
 */
public interface SocialMediaMapper {
    record Registration(String id, String ownerId, String objectKey, String thumbKey, int width, int height,
                        int bytes) {
    }

    record Media(String ownerId, String postId, String objectKey, String thumbKey, String state) {
    }

    record PurgeItem(String id, String objectKey, String thumbKey) {
    }

    String lockOwner(@Param(OWNER) String ownerId);

    long countPending(@Param(OWNER) String ownerId);

    int register(Registration registration);

    int finishUpload(@Param(ID) String id);

    int claim(@Param(OWNER) String ownerId, @Param(ID) String id, @Param(STATE) String state,
              @Param(POST_ID) String postId, @Param(POSITION) Integer position);

    String lockCover(@Param(OWNER) String ownerId);

    int retireCover(@Param(OWNER) String ownerId, @Param(ID) String id);

    int changeCover(@Param(OWNER) String ownerId, @Param(ID) String id);

    int createCover(@Param(OWNER) String ownerId, @Param(ID) String id);

    String readCover(@Param(OWNER) String ownerId);

    Media readMedia(@Param(ID) String id);

    String readEvidence(@Param(POST_ID) String postId, @Param(ID) String id);

    int markExpired();

    int markDeleted(@Param(RETENTION_DAYS) int retentionDays);

    List<PurgeItem> purgeBatch();

    int deletePurged(@Param(ID) String id);
}
