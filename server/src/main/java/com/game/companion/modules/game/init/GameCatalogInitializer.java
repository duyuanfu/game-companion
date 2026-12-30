package com.game.companion.modules.game.init;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.game.companion.modules.game.entity.GameCategory;
import com.game.companion.modules.game.mapper.GameCategoryMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 【游戏品类默认字典】
 *
 * <p>仅在 {@code game_category} 表为空（全新库）时写入默认游戏列表；
 * 已有数据时不再覆盖，后续由管理后台「游戏配置」维护（新增 / 编辑 / 排序 / 停用 / 删除）。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class GameCatalogInitializer implements ApplicationRunner {

    private final GameCategoryMapper gameCategoryMapper;

    /**
     * 默认游戏字典：名称, 图标路径, 排序权重
     */
    private static final List<String[]> DEFAULT_GAMES = new ArrayList<>();

    static {
        DEFAULT_GAMES.add(new String[]{"王者荣耀", "/static/game/honor-of-kings.png", "100"});
        DEFAULT_GAMES.add(new String[]{"英雄联盟", "/static/game/league-of-legends.png", "95"});
        DEFAULT_GAMES.add(new String[]{"英雄联盟手游", "/static/game/lol-mobile.png", "90"});
        DEFAULT_GAMES.add(new String[]{"和平精英", "/static/game/pubg.png", "88"});
        DEFAULT_GAMES.add(new String[]{"无畏契约", "/static/game/valorant.png", "86"});
        DEFAULT_GAMES.add(new String[]{"永劫无间", "/static/game/naraka.png", "84"});
        DEFAULT_GAMES.add(new String[]{"暗区突围", "/static/game/arena-breakout.png", "82"});
        DEFAULT_GAMES.add(new String[]{"三角洲行动", "/static/game/delta-force.png", "80"});
        DEFAULT_GAMES.add(new String[]{"穿越火线", "/static/game/crossfire.png", "78"});
        DEFAULT_GAMES.add(new String[]{"CS2", "/static/game/counter-strike.png", "76"});
        DEFAULT_GAMES.add(new String[]{"金铲铲之战", "/static/game/teamfight-tactics.png", "74"});
        DEFAULT_GAMES.add(new String[]{"蛋仔派对", "/static/game/eggparty.png", "72"});
        DEFAULT_GAMES.add(new String[]{"火箭联盟", "/static/game/rocket-league.png", "70"});
        DEFAULT_GAMES.add(new String[]{"守望先锋", "/static/game/overwatch.png", "68"});
        DEFAULT_GAMES.add(new String[]{"堡垒之夜", "/static/game/fortnite.png", "66"});
        DEFAULT_GAMES.add(new String[]{"皇室战争", "/static/game/clash-royale.png", "64"});
        DEFAULT_GAMES.add(new String[]{"DOTA2", "/static/game/dota2.png", "62"});
        DEFAULT_GAMES.add(new String[]{"第五人格", "/static/game/identity-v.png", "60"});
        DEFAULT_GAMES.add(new String[]{"原神", "/static/game/genshin-impact.png", "58"});
        DEFAULT_GAMES.add(new String[]{"荒野乱斗", "/static/game/brawl-stars.png", "56"});
        DEFAULT_GAMES.add(new String[]{"宝可梦大集结", "/static/game/pokemon-unite.png", "54"});
        DEFAULT_GAMES.add(new String[]{"火影忍者", "/static/game/naruto.png", "52"});
        DEFAULT_GAMES.add(new String[]{"赛车竞速", "/static/game/racing.png", "50"});
        DEFAULT_GAMES.add(new String[]{"星际征途", "/static/game/star-wars.png", "48"});
    }

    @Override
    public void run(ApplicationArguments args) {
        Long count = gameCategoryMapper.selectCount(new LambdaQueryWrapper<>());
        if (count != null && count > 0) {
            return;
        }
        int created = 0;
        for (String[] item : DEFAULT_GAMES) {
            GameCategory category = new GameCategory();
            category.setName(item[0]);
            category.setIcon(item[1]);
            category.setSort(Integer.parseInt(item[2]));
            category.setIsActive(1);
            category.setCreateTime(LocalDateTime.now());
            gameCategoryMapper.insert(category);
            created++;
        }
        log.info("【游戏字典】game_category 为空，已写入 {} 个默认游戏品类，可在管理后台「游戏配置」中调整", created);
    }
}
