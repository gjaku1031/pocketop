package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.net.AndroidPorts;
import io.github.gjaku1031.pocketop.net.PhonePorts;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 우분투의 포트를 폰에서 여는 명령 {@code pocketop port …}. 폰 안에 여는 것은 저절로 되므로 명령은 보는 것과 바깥에 여는 것뿐이다.
 * 여는 것은 밖에서 우분투에 닿는 문이라 폰에서 허용을 받고, 닫는 것은 문을 좁히는 일이라 누구나 한다.
 */
public final class PortCommands {
    private static volatile PhonePorts ports;

    private PortCommands() { }

    /**
     * 포트를 여는 것을 꽂는다. 앱의 서비스가 뜰 때 한 번.
     *
     * @param p 앱에 하나인 것
     */
    public static void use(PhonePorts p) { ports = p; }

    private static String missing(Call call) { return ports == null ? Texts.get(R.string.cmd_port_none) : null; }

    private static int phonePort(Call call) { return call.integer("phone", PhonePorts.numberFor(call.integer("port", 0))); }

    /**
     * 명령을 넣는다.
     *
     * @param cs 넣을 명령 코어
     */
    static void add(Commands cs) {
        cs.add(Command.of("port_status", Texts.get(R.string.cmd_port_status_title)).grade(Grade.ALWAYS)
                .desc(Texts.get(R.string.cmd_port_status_desc))
                .check(PortCommands::missing)
                .body(call -> Reply.ok(status())));
        cs.add(Command.of("port_open", Texts.get(R.string.cmd_port_open_title)).dangerous()
                .desc(Texts.get(R.string.cmd_port_open_desc))
                .integer("port", Texts.get(R.string.cmd_port_guest_arg))
                .optInt("phone", Texts.get(R.string.cmd_port_phone_arg))
                .check(call -> {
                    if (ports == null) return missing(call);
                    int guest = call.integer("port", 0), phone = phonePort(call);
                    if (!PhonePorts.valid(guest, phone)) return Texts.get(R.string.port_bad_number, PhonePorts.LOWEST);
                    try {
                        call.keep(ports.look(guest, phone));   // 비밀번호 로그인을 받는지: 허용 창이 말하고, 허용한 것보다 약해지면 열지 않는다. 연 뒤에도 그렇다
                        return null;
                    } catch (ShownFailure e) {
                        return e.text();
                    }
                })
                .warn(call -> {
                    String s = Texts.get(R.string.port_open_warn, phonePort(call), call.integer("port", 0));
                    return Boolean.TRUE.equals(call.kept()) ? s + "\n" + Texts.get(R.string.port_password) : s;
                })
                .body(call -> {
                    int phone = phonePort(call);
                    boolean password = Boolean.TRUE.equals(call.kept());
                    ports.open(call.integer("port", 0), phone, password);
                    List<String> l = new ArrayList<>();
                    l.add(Texts.get(R.string.port_opened, call.integer("port", 0), phone));
                    l.addAll(howTo(phone));
                    if (password) l.add(Texts.get(R.string.port_password));
                    return Reply.ok(String.join("\n", l));
                }));
        cs.add(Command.of("port_close", Texts.get(R.string.cmd_port_close_title)).grade(Grade.ALWAYS)
                .desc(Texts.get(R.string.cmd_port_close_desc))
                .optInt("port", Texts.get(R.string.cmd_port_close_arg))
                .check(PortCommands::missing)
                .body(call -> {
                    List<Integer> gone = ports.shut(call.integer("port", 0));
                    return Reply.ok(gone.isEmpty() ? Texts.get(R.string.port_outside_none) : Texts.get(R.string.port_closed, numbers(gone)));
                }));
    }

    private static String numbers(List<Integer> l) { return l.stream().map(String::valueOf).collect(Collectors.joining(", ")); }

    private static List<String> howTo(int phone) { return ports.addresses().stream().map(a -> "  ssh -p " + phone + " ubuntu@" + a).collect(Collectors.toList()); }

    private static String status() {
        List<String> l = new ArrayList<>();
        List<Integer> inside = ports.inside(), taken = ports.taken();
        l.add(inside.isEmpty() ? Texts.get(R.string.port_inside_none) : Texts.get(R.string.port_inside, numbers(inside)));
        if (!taken.isEmpty()) l.add(Texts.get(R.string.port_taken, numbers(taken)));
        List<PhonePorts.Outside> outside = ports.outside();
        if (outside.isEmpty()) l.add(Texts.get(R.string.port_outside_none));
        for (PhonePorts.Outside o : outside) {
            l.add(Texts.get(R.string.port_outside, o.guest(), o.phone(), Texts.get(switch (o.state()) {
                case OPEN -> R.string.port_state_open;
                case WAITING -> R.string.port_state_waiting;
                case CHECKING -> R.string.port_state_checking;
                case TAKEN -> R.string.port_state_taken;
                case REFUSED -> R.string.port_state_refused;
                case CHANGED -> R.string.port_state_changed;
                case ANYONE -> R.string.port_state_anyone;
                case NO_FIREWALL -> R.string.port_state_no_firewall;
                case HIDDEN -> R.string.port_state_hidden;
            })));
            if (o.state() == PhonePorts.State.OPEN) l.addAll(howTo(o.phone()));
            if (o.password()) l.add(Texts.get(R.string.port_password));
        }
        String way = AndroidPorts.way();
        if (way != null) l.add(way);
        return String.join("\n", l);
    }
}
