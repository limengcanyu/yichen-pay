package io.github.rock.yichen.pay.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 定时任务的触发时区只有一份来源（ADR 0200）。
 *
 * <p>{@code cron} 的语义是本地时间，Spring 默认取 JVM 默认时区；基础镜像默认 UTC，所以「注解里没写
 * {@code zone}」在容器里就变成按 UTC 触发。{@code ./mvnw verify} 看不见这件事：测试直接调
 * {@code runOnce()}，{@code @Scheduled} 不真触发。这个测试用反射读注解原文（占位符尚未解析），
 * 断言「每个 cron 任务都逐字写着同一个键、每个固定间隔任务都不写 zone」。</p>
 */
class ScheduleZoneTest {

    /** 唯一来源：application.yml 的 yichen.schedule.zone，默认值与 Dockerfile 的 ENV TZ 相同。 */
    private static final String EXPECTED_ZONE = "${yichen.schedule.zone:Asia/Shanghai}";

    private static final String APP_PACKAGE = "io.github.rock.yichen.pay.app";

    private static final Pattern YML_ZONE =
            Pattern.compile("^\\s*zone:\\s*\\$\\{YICHEN_SCHEDULE_ZONE:([^}]*)}", Pattern.MULTILINE);

    private record ScheduleHit(String where, String cron, String zone) {}

    /**
     * 直接遍历 {@code target/classes} 下的 class 文件再反射，绕开容器扫描的包匹配差异：
     * 扫描范围必须是「全部已编译类」，不能取决于 resolver 认不认某个包。
     */
    private static List<ScheduleHit> schedules() {
        Path classes = Path.of("target/classes");
        List<ScheduleHit> hits = new ArrayList<>();
        try (Stream<Path> files = Files.walk(classes)) {
            List<Path> classFiles =
                    files.filter(p -> p.toString().endsWith(".class")).toList();
            for (Path file : classFiles) {
                String relative = classes.relativize(file).toString();
                String className = relative.substring(0, relative.length() - ".class".length())
                        .replace('/', '.')
                        .replace('\\', '.');
                Class<?> type;
                try {
                    type = Class.forName(className, false, ScheduleZoneTest.class.getClassLoader());
                } catch (ClassNotFoundException | LinkageError ex) {
                    continue;
                }
                for (var method : type.getDeclaredMethods()) {
                    Scheduled scheduled = AnnotatedElementUtils.findMergedAnnotation(method, Scheduled.class);
                    if (scheduled == null) {
                        continue;
                    }
                    hits.add(new ScheduleHit(
                            type.getSimpleName() + "#" + method.getName(), scheduled.cron(), scheduled.zone()));
                }
            }
        } catch (IOException ex) {
            throw new IllegalStateException("遍历 target/classes 失败：" + classes.toAbsolutePath(), ex);
        }
        return hits;
    }

    @Test
    void cronTasksDeclareTheSingleSourceZone() {
        var cron = schedules().stream().filter(hit -> !hit.cron().isBlank()).toList();

        assertThat(cron).as("@Scheduled(cron) 少于 9 个说明反射没扫到，这个断言就变成了空真").hasSizeGreaterThanOrEqualTo(9);
        assertThat(cron)
                .as("每个 cron 任务都必须逐字写出 %s——非空挡不住「写了另一个键」", EXPECTED_ZONE)
                .allSatisfy(hit ->
                        assertThat(hit.zone()).as("%s 的 zone", hit.where()).isEqualTo(EXPECTED_ZONE));
    }

    @Test
    void fixedIntervalTasksDoNotDeclareZone() {
        var fixed = schedules().stream().filter(hit -> hit.cron().isBlank()).toList();

        assertThat(fixed).as("固定间隔任务少于 3 个说明反射没扫到").hasSizeGreaterThanOrEqualTo(3);
        assertThat(fixed).as("相对间隔与时区无关，写 zone 只会让人以为间隔会漂").allSatisfy(hit -> assertThat(hit.zone())
                .as("%s 的 zone", hit.where())
                .isEmpty());
    }

    @Test
    void applicationYmlDeclaresScheduleZone() throws IOException {
        String yml = Files.readString(Path.of("src/main/resources/application.yml"), StandardCharsets.UTF_8);
        Matcher matcher = YML_ZONE.matcher(yml);

        assertThat(matcher.find())
                .as("application.yml 里找不到 `zone: ${YICHEN_SCHEDULE_ZONE:...}`（ADR 0200）")
                .isTrue();
        assertThat(EXPECTED_ZONE).isEqualTo("${yichen.schedule.zone:" + matcher.group(1) + "}");
    }

    @Test
    void dockerfileTimezoneMatchesScheduleZone() throws IOException {
        String dockerfile = Files.readString(Path.of("../Dockerfile"), StandardCharsets.UTF_8);
        Matcher tz =
                Pattern.compile("^\\s*ENV\\s+TZ=(\\S+)\\s*$", Pattern.MULTILINE).matcher(dockerfile);
        String yml = Files.readString(Path.of("src/main/resources/application.yml"), StandardCharsets.UTF_8);
        Matcher zone = YML_ZONE.matcher(yml);
        assertThat(zone.find()).isTrue();

        assertThat(tz.find())
                .as("Dockerfile 必须显式声明 ENV TZ：镜像默认 UTC 会让凌晨任务落到营业时段")
                .isTrue();
        assertThat(tz.group(1)).as("容器时区必须与 yichen.schedule.zone 的默认值一致").isEqualTo(zone.group(1));
    }

    @Test
    void scanningDoesNotCollapseToZero() {
        Set<String> files =
                schedules().stream().map(hit -> hit.where().split("#", 2)[0]).collect(Collectors.toSet());

        assertThat(schedules()).as("一条 @Scheduled 都没扫到，下面两段的「全部满足」就是空真").isNotEmpty();
        assertThat(files).as("含 @Scheduled 的类少于 5 个").hasSizeGreaterThanOrEqualTo(5);
    }
}
