package com.eventticketing.reservation.service;

import com.eventticketing.catalog.domain.Seat;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;

class SeatAllocatorTest {
    private Seat seat(String row, int number, int x, int y) {
        var s=new Seat();
        s.setRowIndex(1);
        s.setRowLabel(row);
        s.setLabel(row+"-"+number);
        s.setSeatNumber(number);
        s.setLayoutX(x-9);
        s.setLayoutY(y-9);
        s.setLayoutWidth(18);
        s.setLayoutHeight(18);
        return s;
    }

    @Test void ordersCurvedVerticalRowsByLocationBeforeExcludingAnySeats() {
        var a=seat("L",75,30,20);
        var b=seat("L",4,40,40);
        var c=seat("L",82,40,60);
        var d=seat("L",5,30,80);
        var blocks=SeatOrder.blocks(List.of(d,c,a,b), List.of());
        assertThat(blocks).hasSize(1);
        assertThat(SeatAllocator.choose(blocks,s -> s!=b,2).seats()).containsExactlyInAnyOrder(c,d);
    }

    @Test void aManualPositionGapCannotProduceAnIntactRun() {
        var a=seat("B",1,10,10);
        var b=seat("B",2,30,10);
        a.setAssignmentBlock(1); a.setAssignmentPosition(1);
        b.setAssignmentBlock(1); b.setAssignmentPosition(3);
        var blocks=SeatOrder.blocks(List.of(b,a),List.of());
        assertThat(SeatAllocator.choose(blocks,s->true,2).strategy()).isEqualTo("SAME_ROW");
    }

    @Test void matchingRowsOnAdjacentStandsCannotFormOneContinuousRun() {
        var a=seat("A",1,10,10);
        var b=seat("A",2,30,10);
        var blocks=SeatOrder.blocks(List.of(a,b),List.of(),s -> s == a ? "left" : "right");
        assertThat(blocks).hasSize(2);
        assertThat(SeatAllocator.choose(blocks,s->true,2).strategy()).isEqualTo("NEARBY");
    }

    @Test void twoCloseRunsWithinARowTakePriorityOverSplittingAcrossRows() {
        var a=seat("A",8,10,20);
        var b=seat("A",1,30,20);
        var c=seat("A",4,100,20);
        var d=seat("B",8,10,40);
        var e=seat("B",1,30,40);
        var blocks=SeatOrder.blocks(List.of(a,b,c,d,e), List.of());
        var pick=SeatAllocator.choose(blocks,s->true,3);
        assertThat(pick.strategy()).isEqualTo("SAME_ROW");
        assertThat(pick.seats()).containsExactlyInAnyOrder(a,b,c);
    }

    @Test void tablesAreCircularAndPreferOneTableWithHolesBeforeNearbyTables() {
        var a=seat("T1",7,100,70);
        var b=seat("T1",4,130,100);
        var c=seat("T1",2,100,130);
        var d=seat("T1",9,70,100);
        var e=seat("T2",2,180,100);
        var f=seat("T3",3,400,100);
        var blocks=SeatOrder.blocks(List.of(a,b,c,d,e,f),List.of(
                new SeatOrder.Table("T1",100,100,24),
                new SeatOrder.Table("T2",210,100,24),
                new SeatOrder.Table("T3",430,100,24)));
        var wrap=SeatAllocator.choose(blocks, Set.of(c,d)::contains,2);
        assertThat(wrap.strategy()).isEqualTo("TOGETHER");
        assertThat(wrap.seats()).containsExactlyInAnyOrder(c,d);
        var split=SeatAllocator.choose(blocks,s->s!=b&&s!=d,2);
        assertThat(split.strategy()).isEqualTo("SAME_TABLE");
        assertThat(split.seats()).containsExactlyInAnyOrder(a,c);
        assertThat(SeatAllocator.choose(blocks,s->true,5).seats()).containsExactlyInAnyOrder(a,b,c,d,e);
    }

    @Test void aLegacyRowWithoutCoordinatesFallsBackToItsOriginalNumbers() {
        var first=seat("A",1,10,20);
        first.setLayoutX(null);
        var second=seat("A",2,30,20);
        var fourth=seat("A",4,50,20);
        var blocks=SeatOrder.blocks(List.of(fourth,second,first),List.of());
        assertThat(SeatAllocator.choose(blocks,s->true,2).seats()).containsExactlyInAnyOrder(first,second);
    }
}
