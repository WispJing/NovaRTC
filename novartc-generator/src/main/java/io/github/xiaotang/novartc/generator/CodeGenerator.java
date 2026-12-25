package io.github.xiaotang.novartc.generator;

import com.baomidou.mybatisplus.generator.FastAutoGenerator;
import com.baomidou.mybatisplus.generator.config.OutputFile;
import com.baomidou.mybatisplus.generator.config.rules.DateType;
import com.baomidou.mybatisplus.generator.config.rules.IColumnType;
import com.baomidou.mybatisplus.generator.engine.FreemarkerTemplateEngine;
import org.apache.ibatis.type.JdbcType;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;

/**
 * Created on 2026/3/18 11:35
 *
 * @author tangj
 * @description
 */
public class CodeGenerator {
    private static final IColumnType INSTANT_COLUMN_TYPE = new IColumnType() {
        @Override
        public String getType() {
            return "Instant";
        }

        @Override
        public String getPkg() {
            return "java.time.Instant";
        }
    };

    public static void main(String[] args) {
        // 生成目标模块与父包可通过系统属性覆盖，默认生成到 novartc-server
        // 例如生成 novartc-job 的实体：-Dgen.module=novartc-job -Dgen.parent=io.github.xiaotang.novartc.job
        String targetModule = System.getProperty("gen.module", "novartc-server");
        String parentPackage = System.getProperty("gen.parent", "io.github.xiaotang.novartc.server");
        boolean social = Boolean.getBoolean("gen.social");
        if (social && (!"novartc-server".equals(System.getProperty("gen.module"))
                || !"io.github.xiaotang.novartc.server".equals(System.getProperty("gen.parent")))) {
            throw new IllegalArgumentException("朋友圈生成必须显式指定 novartc-server 模块和服务端包名");
        }
        Path projectRoot = resolveProjectRoot();
        Path javaOutputDir = projectRoot.resolve(targetModule).resolve("src").resolve("main").resolve("java");
        Path mapperOutputDir = projectRoot.resolve(targetModule).resolve("src").resolve("main").resolve("resources").resolve("mappers");

        // 使用 FastAutoGenerator 快速配置代码生成器
        FastAutoGenerator.create("jdbc:mysql://localhost:3307/novartc?useUnicode=true&characterEncoding=utf8&useSSL=false&serverTimezone=UTC&allowPublicKeyRetrieval=true"
                        , "root", "123456")
                .globalConfig(builder -> {
                    builder.author("xiaotang") // 设置作者
                            .outputDir(javaOutputDir.toString())
                            .dateType(DateType.TIME_PACK); // 输出目录
                })
                .dataSourceConfig(builder -> builder.typeConvertHandler((globalConfig, typeRegistry, metaInfo) -> {
                    JdbcType jdbcType = metaInfo.getJdbcType();
                    if (jdbcType == JdbcType.TIMESTAMP) {
                        String typeName = metaInfo.getTypeName();
                        if ("datetime".equalsIgnoreCase(typeName)) {
                            return INSTANT_COLUMN_TYPE;
                        }
                    }
                    return typeRegistry.getColumnType(metaInfo);
                }))
                .packageConfig(builder -> {
                    builder.parent(parentPackage) // 设置父包名
                            .entity("entity.mysql") // 设置实体类包名
                            .mapper("mapper") // 设置 Mapper 接口包名
                            .service("service") // 设置 Service 接口包名
                            .serviceImpl("service.impl") // 设置 Service 实现类包名
                            .pathInfo(Collections.singletonMap(
                                    OutputFile.xml,
                                    mapperOutputDir.toString()
                            )); // 设置 Mapper XML 文件包名
                })
                .strategyConfig(builder -> {
                    // 已生成表记录（生成前按目标模块收窄 addInclude，并用 -Dgen.module/-Dgen.parent 指定输出目标）：
                    // novartc-server: "im_user", "im_friend", "im_friend_request", "im_group_chat", "im_group_member", "im_single_chat",
                    //                 "admin_login_log", "risk_group_mute", "risk_login_alert", "risk_user_control", "im_file"
                    // novartc-job:    "job_info", "job_log"
                    // 朋友圈使用自增或独立主键，不继承带有字符串 id、is_deleted 的 BaseEntity。
                    if (social) {
                        builder.addInclude("im_post", "im_post_media", "im_social_cover", "im_post_like",
                                        "im_post_comment", "im_social_preference", "im_social_notice",
                                        "im_social_outbox", "im_social_report", "im_social_restriction")
                                .entityBuilder().enableLombok().enableTableFieldAnnotation().disableSerialVersionUID()
                                .mapperBuilder().controllerBuilder().disable();
                        return;
                    }
                    builder.addInclude("job_info", "job_log")
                            .entityBuilder()
                            .superClass(parentPackage + ".entity.mysql.BaseEntity")
                            .addSuperEntityColumns("id", "is_deleted", "created_at", "updated_at")
                            .enableLombok() // 启用 Lombok
                            .enableTableFieldAnnotation() // 启用字段注解
                            .logicDeleteColumnName("is_deleted")
                            .disableSerialVersionUID()
                            .enableFileOverride()
                            .mapperBuilder()
                            .serviceBuilder()
                            .controllerBuilder()
                            .disable();
                })
                // 使用 Freemarker 模板引擎
                .templateEngine(new FreemarkerTemplateEngine())
                .execute();
    }

    private static Path resolveProjectRoot() {
        Path current = Path.of("").toAbsolutePath().normalize();
        while (current != null) {
            if (Files.isDirectory(current.resolve("novartc-generator"))
                    && Files.isDirectory(current.resolve("novartc-server"))) {
                return current;
            }
            current = current.getParent();
        }
        throw new IllegalStateException("无法根据当前工作目录定位 NovaRTC 项目根目录");
    }
}
