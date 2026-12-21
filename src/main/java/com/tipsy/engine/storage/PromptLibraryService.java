package com.tipsy.engine.storage;

import com.tipsy.engine.common.ErrorCode;
import com.tipsy.engine.common.TipsyException;
import com.tipsy.engine.room.RoomQuestionDeck;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 主题题包与持久化自定义题库服务（基于嵌入式 H2，重启后不丢失）。
 */
@Service
public class PromptLibraryService {

    private static final Logger log = LoggerFactory.getLogger(PromptLibraryService.class);

    public static final String PACK_CLASSIC = "CLASSIC";
    public static final String PACK_ICEBREAKER = "ICEBREAKER";
    public static final String PACK_ROAST = "ROAST";
    public static final String PACK_LOVE = "LOVE";
    public static final String PACK_OFFICE = "OFFICE";

    private static final List<PromptPackMeta> PACKS = List.of(
            new PromptPackMeta(PACK_CLASSIC, "经典全开", "综合默认题库，大小局通吃"),
            new PromptPackMeta(PACK_ICEBREAKER, "微醺破冰", "新朋友混合局，轻松不社死"),
            new PromptPackMeta(PACK_ROAST, "熟人互撕", "毒舌损友专场，节目效果拉满"),
            new PromptPackMeta(PACK_LOVE, "暧昧升温", "情侣与心动八卦局专属"),
            new PromptPackMeta(PACK_OFFICE, "打工人吐槽", "同事团建与下班解压专场")
    );

    private static final Map<String, Map<String, List<String>>> PACK_PROMPTS = buildPackPrompts();

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public PromptLibraryService(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @PostConstruct
    public void initSchema() {
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS custom_prompts (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY,
                    category VARCHAR(32) NOT NULL,
                    text VARCHAR(120) NOT NULL,
                    created_at TIMESTAMP NOT NULL
                )
                """);
        try {
            jdbc.execute("CREATE UNIQUE INDEX IF NOT EXISTS ux_custom_prompts_cat_text ON custom_prompts(category, text)");
        } catch (Exception ex) {
            // 存量数据已有重复题时唯一索引建不起来：先提示清理，代码层查重兜底仍然生效
            log.warn("custom_prompts 存在重复数据，唯一索引未创建，请清理后再重启：{}", ex.getMessage());
        }
    }

    public List<PromptPackMeta> listPacks() {
        return PACKS;
    }

    public String normalizePackCode(String raw) {
        if (raw == null || raw.isBlank()) {
            return PACK_CLASSIC;
        }
        String upper = raw.trim().toUpperCase();
        return PACKS.stream().anyMatch(p -> p.code().equals(upper)) ? upper : PACK_CLASSIC;
    }

    public List<String> getPackPrompts(String packCode, String category) {
        String pack = normalizePackCode(packCode);
        String cat = RoomQuestionDeck.normalizeCategory(category);
        return PACK_PROMPTS.getOrDefault(pack, Map.of()).getOrDefault(cat, List.of());
    }

    public List<CustomPromptDto> listCustomPrompts(String categoryFilter) {
        if (categoryFilter == null || categoryFilter.isBlank() || "ALL".equalsIgnoreCase(categoryFilter.trim())) {
            return jdbc.query(
                    "SELECT id, category, text, created_at FROM custom_prompts ORDER BY id DESC LIMIT 200",
                    (rs, rowNum) -> new CustomPromptDto(
                            rs.getLong("id"),
                            rs.getString("category"),
                            rs.getString("text"),
                            rs.getTimestamp("created_at").toInstant().toEpochMilli()
                    )
            );
        }
        String cat = RoomQuestionDeck.normalizeCategory(categoryFilter);
        return jdbc.query(
                "SELECT id, category, text, created_at FROM custom_prompts WHERE category = ? ORDER BY id DESC LIMIT 200",
                (rs, rowNum) -> new CustomPromptDto(
                        rs.getLong("id"),
                        rs.getString("category"),
                        rs.getString("text"),
                        rs.getTimestamp("created_at").toInstant().toEpochMilli()
                ),
                cat
        );
    }

    public List<String> listCustomTextsByCategory(String category) {
        String cat = RoomQuestionDeck.normalizeCategory(category);
        return jdbc.queryForList(
                "SELECT text FROM custom_prompts WHERE category = ? ORDER BY id DESC LIMIT 200",
                String.class,
                cat
        );
    }

    public CustomPromptDto addCustomPrompt(String category, String rawText) {
        String cat = RoomQuestionDeck.normalizeCategory(category);
        String clean = validatePrompt(cat, rawText);

        Integer exists = jdbc.queryForObject(
                "SELECT COUNT(*) FROM custom_prompts WHERE category = ? AND text = ?",
                Integer.class,
                cat, clean
        );
        if (exists != null && exists > 0) {
            throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "永久题库里已经有这道题了");
        }

        Instant now = clock.instant();
        KeyHolder keyHolder = new GeneratedKeyHolder();
        try {
            jdbc.update(conn -> {
                PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO custom_prompts (category, text, created_at) VALUES (?, ?, ?)",
                        Statement.RETURN_GENERATED_KEYS
                );
                ps.setString(1, cat);
                ps.setString(2, clean);
                ps.setTimestamp(3, Timestamp.from(now));
                return ps;
            }, keyHolder);
        } catch (DuplicateKeyException ex) {
            // 唯一索引兜底：并发提交同一条题时由数据库约束防重
            throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "永久题库里已经有这道题了");
        }

        long id = keyHolder.getKey() != null ? keyHolder.getKey().longValue() : 0L;
        return new CustomPromptDto(id, cat, clean, now.toEpochMilli());
    }

    public BatchImportResult batchImport(String category, String multilineText) {
        String cat = RoomQuestionDeck.normalizeCategory(category);
        if (multilineText == null || multilineText.isBlank()) {
            throw new TipsyException(ErrorCode.BAD_PROTOCOL, "请输入至少一条题目（每行一条）");
        }
        String[] lines = multilineText.split("\\r?\\n");
        int added = 0;
        int skipped = 0;
        List<String> errors = new ArrayList<>();
        for (String line : lines) {
            String trimmed = line == null ? "" : line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            try {
                addCustomPrompt(cat, trimmed);
                added++;
            } catch (TipsyException ex) {
                skipped++;
                if (errors.size() < 3) {
                    errors.add(trimmed + "（" + ex.getMessage() + "）");
                }
            }
        }
        return new BatchImportResult(added, skipped, List.copyOf(errors));
    }

    public void deleteCustomPrompt(long id) {
        jdbc.update("DELETE FROM custom_prompts WHERE id = ?", id);
    }

    private static String validatePrompt(String cat, String rawText) {
        String clean = rawText == null ? "" : rawText.trim();
        if (clean.length() < 3 || clean.length() > 60) {
            throw new TipsyException(ErrorCode.BAD_PROTOCOL, "题目请控制在 3~60 个字之间");
        }
        if (RoomQuestionDeck.CAT_TEAM_SYNC.equals(cat)
                && !clean.contains("/") && !clean.contains("vs") && !clean.contains("VS")) {
            throw new TipsyException(ErrorCode.BAD_PROTOCOL, "红蓝默契题请用 / 分隔两个选项，例如：吃火锅 / 吃烧烤");
        }
        return clean;
    }

    private static Map<String, Map<String, List<String>>> buildPackPrompts() {
        Map<String, Map<String, List<String>>> map = new LinkedHashMap<>();

        map.put(PACK_ICEBREAKER, Map.of(
                RoomQuestionDeck.CAT_SHADY_VOTE, List.of(
                        "第一眼看过去，在座谁最像隐藏的社交达人？",
                        "如果一起去旅行，谁最适合当全队的攻略大管家？",
                        "在座谁最像是会半夜点一桌烧烤犒劳自己的吃货？",
                        "如果组队参加综艺节目，谁会成为全场的搞笑担当？",
                        "在座谁看起来最高冷，其实熟了之后话最多？",
                        "如果今晚有人提前买单请客，你觉得谁最可能默默结账？",
                        "在座谁的歌单最可能藏着冷门宝藏神曲？",
                        "如果一起玩密室逃脱，谁会是最靠谱的解密大脑？"
                ),
                RoomQuestionDeck.CAT_BOMB_PASS, List.of(
                        "说出一个你最喜欢的周末放松方式",
                        "说出一种绝不会踩雷的夜宵或小吃",
                        "说出一个你想立刻买机票去的城市或国家",
                        "说出一部让你刷过两遍以上的电影或剧",
                        "说出一种你最常点的奶茶或咖啡",
                        "说出一个童年最爱玩的玩具或游戏",
                        "说出一种一闻到就流口水的菜名",
                        "说出一个你手机里离不开的实用 App"
                ),
                RoomQuestionDeck.CAT_TEAM_SYNC, List.of(
                        "周末聚会首选：户外露营晒太阳 / 室内桌游吹空调",
                        "旅行节奏偏好：打卡全部景点 / 酒店睡到自然醒",
                        "点饮品习惯：冰美式或果茶 / 全糖珍珠奶茶",
                        "看电影习惯：必须配爆米花 / 空手专注看电影",
                        "猫狗大战站队：养猫星人 / 养狗星人",
                        "季节偏好：穿短袖吃冰西瓜的夏天 / 吃火锅裹棉被的冬天"
                ),
                RoomQuestionDeck.CAT_SILENT_ACTOR, List.of(
                        "自然地朝对面的人微笑并轻轻点一下头",
                        "端起杯子假装闻一下酒味再放下",
                        "不经意地整理一下袖口或手表位置",
                        "轻轻摸一下自己的右耳垂",
                        "双手托住下巴保持 2 秒钟",
                        "把面前的一件小东西往旁边挪两厘米"
                )
        ));

        map.put(PACK_ROAST, Map.of(
                RoomQuestionDeck.CAT_SHADY_VOTE, List.of(
                        "在座谁最喜欢嘴上喊着“今天不喝了”，结果喝得比谁都猛？",
                        "如果全桌合开一家店，谁最有可能第一个把利润吃垮？",
                        "在座谁的“已经在路上了”含水量最高？",
                        "谁最容易因为一点小事记仇三年还不忘翻旧账？",
                        "在座谁的微信置顶和相册最不敢直接投屏到电视上？",
                        "如果明天流落荒岛，谁会第一个为了半块面包把队友卖了？",
                        "谁最擅长发朋友圈精修一小时，配文假装随手一拍？",
                        "在座谁喝醉后最容易发表感人肺腑但第二天全忘的演讲？"
                ),
                RoomQuestionDeck.CAT_BOMB_PASS, List.of(
                        "说出一个最离谱的放鸽子借口",
                        "说出一个酒桌上最敷衍的客套话",
                        "说出一种让人瞬间社死的公开场面",
                        "说出一个绝不会带前任去的约会地点",
                        "说出一个让人一秒破防的扎心事实",
                        "说出一种花了冤枉钱买过的无用物品",
                        "说出一个喝醉后最容易干出的蠢事",
                        "说出一个最想吐槽损友的坏习惯"
                ),
                RoomQuestionDeck.CAT_TEAM_SYNC, List.of(
                        "损友迟到半小时：表面笑嘻嘻内心记仇 / 当场狂轰滥炸催命",
                        "酒桌保命策略：低调苟住不出错 / 疯狂搞事拉人垫背",
                        "被拍了丑照：勒令当场永久删除 / 自己存下来当表情包",
                        "发现朋友吹牛：默默看破不说破 / 当场拆台补一刀",
                        "借钱不还怎么处理：不好意思开口算了 / 每天转发催债段子",
                        "聚会买单时刻：抢着扫码显豪气 / 假装系鞋带去洗手间"
                ),
                RoomQuestionDeck.CAT_SILENT_ACTOR, List.of(
                        "对着左手边的人偷偷翻一个极轻微的白眼",
                        "憋笑鼓起腮帮子保持 2 秒钟",
                        "假装刚喝到超苦的酒微微皱一下眉头",
                        "用食指轻轻刮一下自己的鼻梁",
                        "故意长叹一口气再装作无事发生",
                        "偷偷在桌沿比一个极小的点赞手势"
                )
        ));

        map.put(PACK_LOVE, Map.of(
                RoomQuestionDeck.CAT_SHADY_VOTE, List.of(
                        "在座谁看起来最佛系，其实谈起恋爱来是最顶级的恋爱脑？",
                        "谁最容易对刚认识三天的人产生“这就是命中注定”的错觉？",
                        "在座谁喝醉了最有可能偷偷给暗恋对象或前任发消息？",
                        "谁最擅长欲擒故纵，让对方琢磨不透？",
                        "在座谁谈恋爱前后的性格反差最大？",
                        "如果今晚有人突然官宣闪婚，你觉得最可能是谁？",
                        "在座谁的择偶标准嘴上很挑，实际一眼心动就全作废？",
                        "谁在暧昧期最容易因为对方一条回复失眠到凌晨三点？"
                ),
                RoomQuestionDeck.CAT_BOMB_PASS, List.of(
                        "说出一个让人一秒心动的瞬间或细节",
                        "说出一个恋爱中最不能接受的雷点",
                        "说出一个最浪漫的约会场景",
                        "说出一首适合表白或暧昧期听的情歌",
                        "说出一个情侣吵架时最常说的话",
                        "说出一种让人立刻下头的约会行为",
                        "说出一个你会反复翻看的聊天记录类型",
                        "说出一个检验两个人合不合适的细节"
                ),
                RoomQuestionDeck.CAT_TEAM_SYNC, List.of(
                        "恋爱更看重：顶级颜值身材 / 极致情绪价值",
                        "遇到喜欢的人：主动出击直接撩 / 暗中观察等对方开口",
                        "情侣冷战怎么办：必须当晚说清楚 / 先各自冷静两天",
                        "能接受查手机吗：互看密码完全透明 / 保留隐私绝不互看",
                        "纪念日礼物偏好：惊喜浪漫仪式感 / 直接问想要什么买",
                        "前任突然发“在吗”：礼貌已读不回 / 好奇点开看想干嘛"
                ),
                RoomQuestionDeck.CAT_SILENT_ACTOR, List.of(
                        "深情盯住你对面的人眼睛看足 3 秒",
                        "对着右手边的人偷偷眨一下单眼",
                        "轻轻咬一下下嘴唇再自然笑一下",
                        "双手捧起杯子慢慢转半圈",
                        "把手轻轻搭在自己锁骨或颈侧 2 秒",
                        "朝离你最远的那个人轻轻挑一下眉"
                )
        ));

        map.put(PACK_OFFICE, Map.of(
                RoomQuestionDeck.CAT_SHADY_VOTE, List.of(
                        "在座谁最像表面认真敲键盘，其实正在工位疯狂摸鱼的人？",
                        "如果明天中了五千万彩票，谁会第一个当场甩辞职信？",
                        "在座谁在群里发“收到！”最快，但实际干活拖到死线？",
                        "谁最擅长在周报里把一件小事写出上市级项目的宏大感？",
                        "在座谁开会时最容易眼神放空神游天外？",
                        "如果老板周五下班前突然加需求，谁的怨气能直接掀翻屋顶？",
                        "在座谁最有可能嘴上说要辞职，结果默默干到拿退休金？",
                        "谁的工位桌面最像是灾难现场但自己啥都找得到？"
                ),
                RoomQuestionDeck.CAT_BOMB_PASS, List.of(
                        "说出一个最丝滑的请假不上班理由",
                        "说出一个职场高频废话或黑话（如赋能、抓手）",
                        "说出一种工位摸鱼神器或摸鱼方式",
                        "说出一个让人血压飙升的甲方/老板语录",
                        "说出一个发工资当天最想干的事情",
                        "说出一种加班续命必备的零食或饮品",
                        "说出一个最让人崩溃的周一早晨瞬间",
                        "说出一个辞职后最想立刻去做的事"
                ),
                RoomQuestionDeck.CAT_TEAM_SYNC, List.of(
                        "选工作更倾向：钱多事多离家近 / 钱少事少不加班",
                        "中了一千万：当场裸辞环游世界 / 装作没事继续上班体验生活",
                        "下班收到工作消息：假装没看见明天回 / 秒回完事图个清净",
                        "公司团建态度：周末团建坚决抵制 / 占用上班时间我就去",
                        "发工资第一件事：先存起来不动 / 先大吃一顿犒劳自己",
                        "职场社交风格：同事绝不处成朋友 / 一起吐槽老板就是战友"
                ),
                RoomQuestionDeck.CAT_SILENT_ACTOR, List.of(
                        "假装突然收到老板微信似的低头皱眉看桌面",
                        "抬手揉一下自己的太阳穴或眉心",
                        "假装困得不行强忍着打一个无声哈欠",
                        "用指节在桌面上假装敲两下键盘",
                        "活动一下酸痛的肩膀和脖子",
                        "端起酒杯像敬老板一样微微举起一下再放下"
                )
        ));

        return Map.copyOf(map);
    }

    public record PromptPackMeta(String code, String name, String description) {
    }

    public record CustomPromptDto(long id, String category, String text, long createdAtMs) {
    }

    public record BatchImportResult(int added, int skipped, List<String> errors) {
    }
}
