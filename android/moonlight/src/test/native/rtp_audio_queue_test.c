// 순서가 바뀌어 온 소리 패킷을 잃은 것으로 치지 않는지. 진짜 common-c 의 RtpAudioQueue.c 와 nanors 를 링크하고 시계만 가짜로 둔다.
// 받는 쪽은 AudioStream.c 의 AudioReceiveThreadProc 과 같은 차례로 큐를 부른다. 돌리는 곳: tools/ci/native-test.sh
#include "Limelight-internal.h"

#include <rs.h>
#include <stdio.h>

#define AUDIO 97
#define FEC 127
#define SHARD 40        // 소리 패킷 하나의 알맹이 바이트
#define PACKET_US 5000  // 소리 묶음 하나의 길이

// RtpAudioQueue.c 가 바라는 바깥 것
LiLogMessage LogMessageCb;
int AudioPacketDuration = PACKET_US / 1000;
static uint64_t nowUs;
uint64_t PltGetMicroseconds(void) { return nowUs; }

#define CHECK(what, cond) do { if (!(cond)) { fprintf(stderr, "실패: %s (%s:%d)\n", what, __FILE__, __LINE__); exit(1); } } while (0)

static RTP_AUDIO_QUEUE queue;
static unsigned int expected;   // 다음에 나와야 할 묶음 번호
static int played, lost;

static void start(void) {
    RtpaInitializeQueue(&queue);
    nowUs = 1000000;
    expected = 0;
    played = lost = 0;
}

static uint8_t content(unsigned int seq, int at) { return (uint8_t)(seq * 31 + at * 7 + (seq >> 8)); }

// 소리 묶음 하나가 나왔다: 차례가 맞고 알맹이가 그대로여야 한다. length 0 은 잃은 자리
static void out(const RTP_PACKET *packet, int length) {
    if (length == 0) {
        lost++;
    }
    else {
        CHECK("차례대로 나온다", packet->sequenceNumber == U16(expected));
        CHECK("길이", length == (int)sizeof(RTP_PACKET) + SHARD);
        for (int i = 0; i < SHARD; i++) CHECK("알맹이", ((const uint8_t *)(packet + 1))[i] == content(packet->sequenceNumber, i));
        played++;
    }
    expected++;
}

static void receive(RTP_PACKET *packet, int length) {
    int status = RtpaAddPacket(&queue, packet, (uint16_t)length);
    if (RTPQ_HANDLE_NOW(status)) {
        out(packet, length);
    }
    else if (RTPQ_PACKET_READY(status)) {
        uint16_t size;
        PRTP_PACKET ready;
        while ((ready = RtpaGetQueuedPacket(&queue, 0, &size)) != NULL) {
            out(ready, size);
            free(ready);
        }
    }
}

// 번호 seq 의 소리 패킷이 atUs 에 온다
static void audio(uint64_t atUs, unsigned int seq) {
    struct { RTP_PACKET rtp; uint8_t data[SHARD]; } p = { 0 };
    nowUs = atUs;
    p.rtp.header = 0x80;
    p.rtp.packetType = AUDIO;
    p.rtp.sequenceNumber = U16(seq);
    p.rtp.timestamp = seq * AudioPacketDuration;
    for (int i = 0; i < SHARD; i++) p.data[i] = content(U16(seq), i);
    receive(&p.rtp, sizeof(p));
}

// 번호 base 에서 시작하는 네 묶음의 되살리기 패킷 (index 0·1) 이 atUs 에 온다
static void parity(uint64_t atUs, unsigned int base, int index) {
    struct { RTP_PACKET rtp; AUDIO_FEC_HEADER fec; uint8_t data[SHARD]; } p = { 0 };
    uint8_t shards[RTPA_TOTAL_SHARDS][SHARD];
    uint8_t *rows[RTPA_TOTAL_SHARDS];
    for (int s = 0; s < RTPA_TOTAL_SHARDS; s++) {
        rows[s] = shards[s];
        for (int i = 0; i < SHARD; i++) shards[s][i] = s < RTPA_DATA_SHARDS ? content(U16(base + s), i) : 0;
    }
    CHECK("되살리기 패킷 만들기", reed_solomon_encode(queue.rs, rows, RTPA_TOTAL_SHARDS, SHARD) == 0);
    nowUs = atUs;
    p.rtp.header = 0x80;
    p.rtp.packetType = FEC;
    p.fec.fecShardIndex = (uint8_t)index;
    p.fec.payloadType = AUDIO;
    p.fec.baseSequenceNumber = BE16(U16(base));
    p.fec.baseTimestamp = BE32(base * AudioPacketDuration);
    memcpy(p.data, shards[RTPA_DATA_SHARDS + index], SHARD);
    receive(&p.rtp, sizeof(p));
}

// 첫 묶음(0~3)은 맞추느라 버려진다. 4~11 을 고르게 받아 큐를 맞추고, late 면 지난 블록의 패킷을 하나 늦게 주어 "순서가 바뀌는 망" 으로 알린다
static uint64_t settle(bool late) {
    uint64_t t = 1000000;
    start();
    for (unsigned int s = 0; s < 4; s++, t += PACKET_US) audio(t, s);
    expected = 4;
    for (unsigned int s = 4; s < 12; s++, t += PACKET_US) audio(t, s);
    if (late) audio(t - 1, 5);
    CHECK("고르게 온 것은 그대로 나온다", played == 8 && lost == 0 && queue.receivedOosData == late);
    return t;
}

// 블록의 뒤 둘이 다음 블록의 첫 패킷보다 늦게 왔다. 순서가 바뀌는 망이면 블록 길이(20ms) + 10ms 까지는 기다려야 한다
static void waitsForTheWholeBlock(void) {
    uint64_t t = settle(true);
    audio(t, 12);
    audio(t + 5000, 13);
    audio(t + 20000, 16);
    CHECK("다음 블록이 시작했다고 바로 포기하지 않는다", lost == 0);
    audio(t + 23000, 14);
    audio(t + 23100, 15);
    CHECK("늦게 온 둘과 기다리던 다음 블록이 모두 나온다", lost == 0 && expected == 17);
    RtpaCleanupQueue(&queue);
}

// 정말 잃었으면 끝없이 기다리지 않는다
static void givesUpAfterTheWait(void) {
    uint64_t t = settle(true);
    audio(t, 12);
    audio(t + 5000, 13);
    audio(t + 20000, 16);
    audio(t + 25000, 17);
    CHECK("아직 기다린다", lost == 0);
    audio(t + 30100, 18);
    CHECK("30ms 를 넘기면 두 자리를 비우고 이어 간다", lost == 2 && expected == 19);
    RtpaCleanupQueue(&queue);
}

// 순서가 바뀐 적이 없는 망에서는 전처럼 다음 블록이 시작하면 바로 넘어간다 (소리가 더 늦어지지 않는다)
static void orderedNetworkStillSkipsAtOnce(void) {
    uint64_t t = settle(false);
    audio(t, 12);
    audio(t + 5000, 13);
    audio(t + 20000, 16);
    CHECK("바로 넘어간다", lost == 2 && expected == 17);
    RtpaCleanupQueue(&queue);
}

// 다음 블록의 첫 패킷이 앞 블록을 통째로 앞질렀다
static void wholeBlockOvertaken(void) {
    uint64_t t = settle(true);
    audio(t, 16);
    for (unsigned int s = 12; s < 16; s++) audio(t + 1000 + (s - 12) * 100, s);
    CHECK("앞지른 패킷 하나 때문에 블록 하나를 버리지 않는다", lost == 0 && expected == 17);
    RtpaCleanupQueue(&queue);
}

// 기다리던 패킷이 차례에 맞게 오면, 그것으로 되살릴 수 있게 된 나머지도 그 자리에서 나와야 한다
static void inOrderPacketCompletesRecovery(void) {
    uint64_t t = settle(false);
    parity(t, 12, 0);
    parity(t + 100, 12, 1);
    audio(t + 200, 12);
    audio(t + 300, 13);
    CHECK("둘만 와도 되살리기 둘로 넷이 나온다", lost == 0 && expected == 16);
    RtpaCleanupQueue(&queue);
}

typedef struct { uint64_t atUs; unsigned int seq; int parity; } ARRIVAL;

static int byTime(const void *a, const void *b) {
    const ARRIVAL *x = a, *y = b;
    if (x->atUs != y->atUs) return x->atUs < y->atUs ? -1 : 1;
    return x->seq != y->seq ? (x->seq < y->seq ? -1 : 1) : x->parity - y->parity;
}

// 하나도 잃지 않고 15% 만 5~25ms 늦게 오는 망 (소리 100초). 돌려주는 값은 잃은 것으로 친 묶음 수
static int reorderedNetwork(void) {
    enum { BLOCKS = 5000, ALL = BLOCKS * RTPA_TOTAL_SHARDS };
    static ARRIVAL arrivals[ALL];
    unsigned int r = 12345;
    for (int i = 0; i < ALL; i++) {
        int shard = i % RTPA_TOTAL_SHARDS;
        ARRIVAL *a = &arrivals[i];
        a->seq = (unsigned int)(i / RTPA_TOTAL_SHARDS) * RTPA_DATA_SHARDS + (shard < RTPA_DATA_SHARDS ? shard : 0);
        a->parity = shard < RTPA_DATA_SHARDS ? 0 : shard - RTPA_DATA_SHARDS + 1;
        // 되살리기 패킷은 블록의 마지막 소리 패킷 바로 뒤에 나간다
        a->atUs = 1000000 + (uint64_t)(a->parity ? a->seq + RTPA_DATA_SHARDS - 1 : a->seq) * PACKET_US + (uint64_t)a->parity * 50;
        r = r * 1103515245u + 12345u;
        if ((r >> 16) % 100 < 15) {
            r = r * 1103515245u + 12345u;
            a->atUs += 5000 + (r >> 16) % 20000;
        }
    }
    qsort(arrivals, ALL, sizeof(arrivals[0]), byTime);
    start();
    expected = RTPA_DATA_SHARDS;
    for (int i = 0; i < ALL; i++) {
        if (arrivals[i].parity) parity(arrivals[i].atUs, arrivals[i].seq, arrivals[i].parity - 1);
        else audio(arrivals[i].atUs, arrivals[i].seq);
    }
    RtpaCleanupQueue(&queue);
    return lost;
}

int main(void) {
    int gaveUp = reorderedNetwork();
    printf("순서만 15%% 바뀐 망, 묶음 20000개: 잃은 것으로 친 묶음 %d개\n", gaveUp);
    waitsForTheWholeBlock();
    givesUpAfterTheWait();
    orderedNetworkStillSkipsAtOnce();
    wholeBlockOvertaken();
    inOrderPacketCompletesRecovery();
    CHECK("순서만 바뀐 망에서는 거의 잃지 않는다", gaveUp <= 10);
    printf("rtp_audio_queue_test: 통과\n");
    return 0;
}
