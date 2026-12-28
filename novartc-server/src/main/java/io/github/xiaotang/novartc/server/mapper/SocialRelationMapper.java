package io.github.xiaotang.novartc.server.mapper;

import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 关系写入及其影响范围，不依赖异步重建的 IM 缓存。 */
public interface SocialRelationMapper {
    List<String> mutualViewers(@Param("first") String first, @Param("second") String second);

    String canonicalUserId(@Param("id") String id);

    int removePair(@Param("owner") String owner, @Param("target") String target);

    record Pair(String forward, String reverse, String first, String second, String requestId) {
    }

    int establishPair(Pair pair);
}
