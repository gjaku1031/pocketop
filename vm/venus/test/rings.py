# gdb 안에서 돈다: 렌더러의 Mesa 링이 어디서 멈췄는지 한 줄씩. 게스트가 멈췄다고 알릴 때 test-qemu.sh 가 부른다.
#   tail != cur 인데 잠자고(asleep) IDLE 이면 깨우기를 놓친 것이다
import gdb

for thread in gdb.selected_inferior().threads():
    thread.switch()
    frame = gdb.newest_frame()
    names = []
    ring = None
    while frame:
        names.append(frame.name() or "?")
        if frame.name() == "vkr_ring_thread":
            frame.select()
            ring = gdb.parse_and_eval("ring")
        frame = frame.older()
    print("THREAD %s: %s" % (thread.name, " < ".join(names[:7])))
    if ring:
        c = ring["control"]
        read = lambda name: int(c[name].dereference())
        print("RING head=%u tail=%u cur=%u status=0x%x pending_notify=%d asleep=%d" % (
            read("head"), read("tail"), int(ring["buffer"]["cur"]), read("status"),
            int(ring["pending_notify"]), "pthread_cond_wait" in " ".join(names) or "cnd_wait" in names))
