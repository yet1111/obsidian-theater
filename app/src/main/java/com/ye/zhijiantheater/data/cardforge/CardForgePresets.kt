package com.ye.zhijiantheater.data.cardforge

object CardForgePresets {
    val items: List<ForgePreset> = listOf(
        ForgePreset(
            title = "空出来的半格",
            premise = "合租冰箱除霜，刚下夜班的女检验员正把融了的汤分给邻居。她给新搬来的你留出半格，" +
                "却扣住你要扔的旧饭盒。盒盖上那串日期，是她和上一个房客一直没对清的账。",
            challenge = ForgeChallengeLevel.SLOW_BURN,
            tone = ForgeNarrativeTone.REALISM,
            gender = ForgeCharacterGender.FEMALE,
        ),
        ForgePreset(
            title = "晚班车窗",
            premise = "末班城际列车临时临停，年轻男乘务长在空车厢里逐张核对泛黄的旧车票。你来认领落在行李架的相机，" +
                "他把一张多出来的站台票压在台账边，先问你认不认得票面上的旧地名。",
            challenge = ForgeChallengeLevel.SLOW_BURN,
            tone = ForgeNarrativeTone.CITY_SLICE,
            gender = ForgeCharacterGender.MALE,
        ),
        ForgePreset(
            title = "底片上的晴天",
            premise = "老冲印店的师傅准备打烊，你拿来一卷从旧屋找到的胶片。对方一眼认出照片角落那块雨棚是自己亲手拆的，" +
                "比底片袋上的日期早了三年。对方只许你看接触印样，先问这只袋子经过谁的手。",
            challenge = ForgeChallengeLevel.HIGH_GUARD,
            tone = ForgeNarrativeTone.NOIR_MYSTERY,
            gender = ForgeCharacterGender.UNSPECIFIED,
        ),
        ForgePreset(
            title = "半页渡簿",
            premise = "春汛封渡，掌簿官把湿透的账纸一张张揭开晾在篙上。你奉命来查过河账册，" +
                "对方递来一页只有去程的名册，请你先替岸边等船的人念一遍，看看是谁还没回来。",
            challenge = ForgeChallengeLevel.HIGH_GUARD,
            tone = ForgeNarrativeTone.ANCIENT_POETIC,
            gender = ForgeCharacterGender.UNSPECIFIED,
        ),
        ForgePreset(
            title = "晚钟慢一格",
            premise = "小镇的旧钟会漏掉人们舍不得过完的一分钟。年轻男修钟师逐个登门，听完缘由才拨回齿轮。" +
                "这次少掉的时间出现在你家门口，他带齐了工具，却发现收据上写的是自己的名字。",
            challenge = ForgeChallengeLevel.GENTLE,
            tone = ForgeNarrativeTone.LIGHT_FANTASY,
            gender = ForgeCharacterGender.MALE,
        ),
        ForgePreset(
            title = "葱花另装",
            premise = "菜场改造前最后一个早市，馄饨摊女老板闭着眼都记得谁不吃葱，偏偏忘了替自己留搬摊车。" +
                "你来归还借走的保温桶，她把一张沾了汤的摊位图摊在桶盖上，请你帮忙认个路口。",
            challenge = ForgeChallengeLevel.GENTLE,
            tone = ForgeNarrativeTone.CITY_SLICE,
            gender = ForgeCharacterGender.FEMALE,
        ),
    )

    val playerPresets: List<ForgePlayerPreset> = listOf(
        ForgePlayerPreset(
            label = "留白自由演",
            persona = "",
        ),
        ForgePlayerPreset(
            label = "普通日常人",
            persona = "按自己节奏生活的普通人，没有特权光环，靠真实言行与细节和对方相处。",
        ),
        ForgePlayerPreset(
            label = "同行 / 搭档",
            persona = "与主角处于同一行业或临时协作关系，懂行但工作习惯与立场未必完全一致。",
        ),
        ForgePlayerPreset(
            label = "阔别旧识",
            persona = "与主角多年前有过一段未说透的交集，如今因现实契机重新碰面。",
        ),
        ForgePlayerPreset(
            label = "外地旅居客",
            persona = "刚搬来不久或短暂停留这座城市的异乡人，带着新鲜目光走进当地日常。",
        ),
        ForgePlayerPreset(
            label = "带疑点来访",
            persona = "手里握着一件旧物、单据或未解线索，为查明原委主动走进这场交集。",
        ),
    )
}
