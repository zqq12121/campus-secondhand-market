package com.campustrade.module.want;

import com.campustrade.common.Consts.GoodsStatus;
import com.campustrade.infra.mq.GoodsOnSaleEvent;
import com.campustrade.module.goods.entity.Goods;
import com.campustrade.module.goods.mapper.GoodsMapper;
import org.junit.jupiter.api.Test;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 按 id 取最新状态：仍在售才匹配，消费前已下架或删除的跳过 */
class WantMatchListenerTest {

    private final GoodsMapper goodsMapper = mock(GoodsMapper.class);
    private final WantMatchService service = mock(WantMatchService.class);
    private final WantMatchListener listener = new WantMatchListener(goodsMapper, service);

    private static Goods goods(int status) {
        Goods g = new Goods();
        g.setId(301L);
        g.setStatus(status);
        return g;
    }

    @Test
    void onSaleGoodsIsMatched() {
        Goods g = goods(GoodsStatus.ON_SALE);
        when(goodsMapper.selectById(301L)).thenReturn(g);
        listener.onGoodsOnSale(new GoodsOnSaleEvent(301L));
        verify(service).match(g);
    }

    @Test
    void offShelfOrDeletedGoodsIsSkipped() {
        when(goodsMapper.selectById(301L)).thenReturn(goods(GoodsStatus.OFF_SHELF));
        listener.onGoodsOnSale(new GoodsOnSaleEvent(301L));
        when(goodsMapper.selectById(301L)).thenReturn(null);
        listener.onGoodsOnSale(new GoodsOnSaleEvent(301L));
        verify(service, never()).match(any());
    }
}
