package com.campustrade.module.want;

import com.campustrade.common.Consts.GoodsStatus;
import com.campustrade.infra.mq.GoodsOnSaleEvent;
import com.campustrade.infra.mq.RabbitConfig;
import com.campustrade.module.goods.entity.Goods;
import com.campustrade.module.goods.mapper.GoodsMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/** 商品上架 → 通知匹配的求购者。抛出异常由容器重试，耗尽后进死信队列 */
@Component
@RequiredArgsConstructor
public class WantMatchListener {

    private final GoodsMapper goodsMapper;
    private final WantMatchService wantMatchService;

    @RabbitListener(queues = RabbitConfig.WANT_MATCH_QUEUE)
    public void onGoodsOnSale(GoodsOnSaleEvent event) {
        Goods g = goodsMapper.selectById(event.goodsId());
        // 消费时已下架、售出或删除的不再提醒
        if (g != null && g.getStatus() == GoodsStatus.ON_SALE) {
            wantMatchService.match(g);
        }
    }
}
