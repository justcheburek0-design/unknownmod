"""Local disposable 26.1.2 Fabric fixture only. Run from the fixture directory."""
import base64, io, json, os, queue, socket, subprocess, threading, time, uuid, zlib
from pathlib import Path


def var(n):
    return bytes([n]) if n < 128 else bytes([128 | (n & 127)]) + var(n >> 7)


def number(stream):
    result = 0
    for i in range(5):
        part = stream.read(1)
        if not part:
            raise EOFError
        result |= (part[0] & 127) << (7 * i)
        if part[0] < 128:
            return result
    raise ValueError('bad VarInt')


def string(text):
    data = text.encode()
    return var(len(data)) + data


def text(stream):
    return stream.read(number(stream)).decode()


class Viewer:
    def __init__(self, name, port):
        self.name = name
        self.events = []
        self.error = None
        self.sock = socket.create_connection(('127.0.0.1', port), timeout=50)
        self.stream = self.sock.makefile('rb')
        self.compressed = False
        self.send(0, var(775) + string('localhost') + port.to_bytes(2, 'big') + var(2))
        self.send(0, string(name) + uuid.uuid4().bytes)
        packet, data = self.recv()
        if packet == 3:
            self.compressed = True
            packet, data = self.recv()
        assert packet == 2, (name, packet)
        self.id = data[:16]
        self.send(3)
        self.send(0, string('en_us') + bytes([4, 0, 1, 127, 1, 0, 1, 0]))
        while True:
            packet, data = self.recv()
            if packet == 3:
                self.send(3)
                break
            if packet in (4, 5):
                self.send(packet, data)
            elif packet == 14:
                self.send(7, b'\0')
            elif packet == 2:
                raise RuntimeError('configuration disconnect')
        threading.Thread(target=self.play, daemon=True).start()

    def send(self, packet, data=b''):
        raw = var(packet) + data
        if self.compressed:
            raw = b'\0' + raw
        self.sock.sendall(var(len(raw)) + raw)

    def recv(self):
        buf = io.BytesIO(self.stream.read(number(self.stream)))
        if self.compressed and number(buf):
            buf = io.BytesIO(zlib.decompress(buf.read()))
        return number(buf), buf.read()

    def play(self):
        voice = False
        try:
            while True:
                packet, data = self.recv()
                if packet == 11:
                    self.send(11, bytes.fromhex('41200000'))  # 10 chunks per tick
                elif packet == 44:
                    self.send(28, data)
                elif packet == 49:
                    self.entity_id = int.from_bytes(data[:4], 'big', signed=True)
                elif packet == 72:
                    self.send(0, var(number(io.BytesIO(data))))
                    self.send(44)
                    if not voice:
                        self.send(22, string('minecraft:register') + b'voicechat:states\0voicechat:state\0voicechat:secret')
                        self.send(22, string('voicechat:request_secret') + (20).to_bytes(4, 'big'))
                        voice = True
                elif packet == 68:
                    self.send(12, b'\0')
                if packet == 24 and not text(io.BytesIO(data)).startswith('voicechat:state'):
                    continue
                if packet in (1, 20, 24, 68, 69, 70, 82, 99, 102, 108, 121):
                    self.events.append((packet, data))
        except Exception as exc:
            self.error = exc

    def profile(self, target, expected, listed):
        assert self.error is None, repr(self.error)
        # Read the last ADD for this UUID, including its texture properties and TAB flag.
        for packet, data in reversed(self.events):
            if packet != 70 or not data[0] & 1 or target.id not in data:
                continue
            buf = io.BytesIO(data[data.index(target.id) + 16:])
            name = text(buf)
            props = {}
            for _ in range(number(buf)):
                key, value = text(buf), text(buf)
                props[key] = value
                if buf.read(1) == b'\1':
                    text(buf)
            if data[0] & 2:
                assert buf.read(1) == b'\0', 'expected offline profile'
            if data[0] & 4:
                number(buf)
            assert data[0] & 8
            tab = buf.read(1) == b'\1'
            skins = json.loads(base64.b64decode(props['textures']))['textures'] if 'textures' in props else {}
            print(self.name, 'sees', target.name, name, 'listed', tab, 'textures', list(skins))
            assert (name, tab) == (expected, listed)
            if name == 'JustPlayer':
                assert set(skins) == {'SKIN'}
            else:
                if skins:
                    owner = json.loads(base64.b64decode(props['textures']))['profileName']
                    assert owner.lower() == target.name.lower(), owner
            return
        raise AssertionError(('missing ADD', self.name, target.name, self.error))


def run():
    assert 'server-ip=127.0.0.1' in Path('server.properties').read_text().splitlines()
    assert 'bind_address=127.0.0.1' in Path('config/voicechat/voicechat-server.properties').read_text().splitlines()
    with socket.socket() as sock:
        sock.bind(('127.0.0.1', 0))
        port = sock.getsockname()[1]
    proc = subprocess.Popen([os.environ['JAVA_HOME'] + '/bin/java', '-Xmx1G', '-jar', 'launcher.jar', 'nogui', '--port', str(port), '--world', 'probe-' + uuid.uuid4().hex], stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    assert proc.stdin and proc.stdout
    stdin, stdout = proc.stdin, proc.stdout
    logs = queue.Queue()

    def drain():
        for line in stdout:
            if any(k in line for k in ('ERROR', 'logged in', 'Exception', 'Done (', 'UnknownMod', 'voicechat]', 'lost connection', 'CHECK_', 'Unknown or incomplete')):
                print(line.strip()[:190])
            logs.put(line)

    def wait(marker, timeout=10):
        end = time.monotonic() + timeout
        while time.monotonic() < end:
            if marker in logs.get(timeout=end - time.monotonic()):
                return
        raise TimeoutError(marker)

    def command(cmd):
        stdin.write(cmd + '\n')
        stdin.flush()

    threading.Thread(target=drain, daemon=True).start()
    try:
        wait('Done (', 55)
        command('difficulty peaceful')  # Prevent natural mobs from contaminating damage tests.
        command('unknown worldgen status')
        wait('Worldgen full chance')
        a = Viewer('AshQuartz', port)
        wait('logged in with entity id')
        b = Viewer('BirchLake', port)
        wait('logged in with entity id')
        time.sleep(2)
        for viewer, other in ((a, b), (b, a)):
            viewer.profile(viewer, viewer.name, False)
            viewer.profile(other, 'JustPlayer', False)
            states = [data for packet, data in viewer.events if packet == 24 and other.id in data]
            print('voice states for peer', len(states))
            assert states and all(other.name.encode() not in data and b'JustPlayer' in data for data in states)
        command('unknown reveal player AshQuartz')
        time.sleep(2)
        b.profile(a, a.name, True)
        a.profile(b, 'JustPlayer', False)
        command('unknown reveal cancel')
        wait('Revelation cancelled')
        time.sleep(2)
        b.profile(a, 'JustPlayer', False)
        a.profile(a, a.name, False)
        print('TWO VIEWERS PASS')
        victim, attacker = str(uuid.UUID(bytes=a.id)), str(uuid.UUID(bytes=b.id))
        command(f'tag {victim} add probe_victim')
        command('gamerule minecraft:keep_inventory true')

        # Establish entity tracking before testing a change in the main-hand slot.
        def equipment_updates():
            return [data for pid, data in a.events if pid == 102
                    and number(io.BytesIO(data)) == b.entity_id]

        command(f'tp {victim} 7 -60 7')
        command(f'tp {attacker} 9 -60 7')
        command(f'item replace entity {attacker} weapon.mainhand with minecraft:stick')
        for _ in range(100):
            if equipment_updates():
                break
            time.sleep(0.1)
        assert equipment_updates(), 'observer not tracking attacker equipment before sword test'
        print('CONTROL: observer received equipment for', b.entity_id)
        a.events.clear()
        b.events.clear()
        command(f'item replace entity {attacker} weapon.mainhand with minecraft:iron_sword[minecraft:custom_name="AshQuartz"]')
        command('execute at ' + victim + ' run summon minecraft:item ~ ~1 ~ {UUID:[I;1,2,3,4],PickupDelay:32767s,Item:{id:"minecraft:iron_sword",count:1,components:{"minecraft:custom_name":"AshQuartz"}}}')
        drop_uuid = bytes.fromhex('00000001000000020000000300000004')
        for _ in range(60):
            if equipment_updates() and any(pid == 1 and drop_uuid in data for pid, data in a.events):
                break
            time.sleep(0.1)
        time.sleep(0.25)
        spawned = {number(io.BytesIO(data)) for pid, data in a.events if pid == 1 and drop_uuid in data}
        print('drop', spawned, 'client errors', a.error, b.error)
        equipment = equipment_updates()
        drops = [data for pid, data in a.events if pid == 99 and number(io.BytesIO(data)) in spawned]
        assert equipment and drops, ('missing public item packets', len(equipment), len(drops))
        assert all(a.name.encode() not in data for data in equipment + drops), 'public item leaked name'
        assert any(a.name.encode() in data for pid, data in b.events if pid in (20, 108)), 'owner lost name'
        print('PUBLIC ITEMS PASS', len(equipment), len(drops), 'owner name retained')

        def kill(label, mode, source=None):
            a.events.clear()
            b.events.clear()
            command(f'damage {victim} 1000 ' + (source or f'minecraft:player_attack by {attacker}'))
            for _ in range(60):
                if any(packet == 82 for packet, _ in a.events):
                    break
                time.sleep(0.1)
            else:
                raise AssertionError(('no respawn', label, a.error))
            time.sleep(0.8)
            command(f'execute if entity @a[tag=probe_victim,gamemode={mode}] run say CHECK_{label}')
            wait('CHECK_' + label, 4)
            b.profile(a, 'JustPlayer', False)
            assert not a.error and not b.error
            messages = [data for packet, data in b.events if packet == 121]
            if label != 'hunt':
                assert not any(a.name.encode() in data for data in messages), 'hidden victim leaked'
            assert not any(b'WrongName' in data for data in messages), 'custom weapon leaked'
            assert any(b'death.' in data for data in messages), 'death notice missing'
            assert not any(a.name.encode() in data for packet, data in a.events if packet == 68)

        command(f'item replace entity {attacker} weapon.mainhand with minecraft:iron_sword[minecraft:custom_name="WrongName"]')
        kill('ordinary', 'survival')
        command('unknown reveal player AshQuartz')
        time.sleep(1)
        b.profile(a, a.name, True)
        kill('hunt', 'spectator')
        command('unknown ghost AshQuartz')
        wait('Player restored')
        command(f'item replace entity {attacker} weapon.mainhand with minecraft:iron_sword[minecraft:custom_name="AshQuartz"]')
        kill('named', 'spectator')
        command('unknown ghost AshQuartz')
        wait('Player restored')
        command(f'damage {victim} 2 minecraft:player_attack by {attacker}')
        wait('Applied 2.0 damage')
        command(f'item replace entity {attacker} weapon.mainhand with minecraft:stick')
        time.sleep(1)
        kill('fall_after_swap', 'spectator', 'minecraft:fall')
        command('unknown ghost AshQuartz')
        wait('Player restored')
        command(f'damage {victim} 2 minecraft:player_attack by {attacker}')
        wait('Applied 2.0 damage')
        command(f'item replace entity {attacker} weapon.mainhand with minecraft:iron_sword[minecraft:custom_name="AshQuartz"]')
        time.sleep(1)
        kill('late_swap', 'survival', 'minecraft:fall')
        command(f'damage {victim} 2 minecraft:player_attack by {attacker}')
        wait('Applied 2.0 damage')
        time.sleep(16)
        kill('expired_hit', 'survival', 'minecraft:generic')

        c = Viewer('CedarVale', port)
        wait('logged in with entity id')
        finisher = str(uuid.UUID(bytes=c.id))
        command(f'item replace entity {finisher} weapon.mainhand with minecraft:iron_sword')
        command(f'damage {victim} 2 minecraft:player_attack by {attacker}')
        wait('Applied 2.0 damage')
        time.sleep(1)
        kill('third_party_finisher', 'survival', f'minecraft:player_attack by {finisher}')
        assert c.error is None, repr(c.error)

        command('scoreboard objectives add blocked minecraft.custom:minecraft.damage_blocked_by_shield')
        command(f'item replace entity {victim} weapon.offhand with minecraft:shield')
        command(f'tp {victim} 7 -60 7 -90 0')
        command(f'tp {attacker} 9 -60 7')
        time.sleep(1)
        a.send(67, b'\x01\x01\xc2\xb4\x00\x00\x00\x00\x00\x00')  # Offhand, sequence 1, yaw -90, pitch 0
        time.sleep(1)
        command(f'damage {victim} 3 minecraft:player_attack by {attacker}')
        command(f'execute if score {victim} blocked matches 1.. run say CHECK_shield_block')
        wait('CHECK_shield_block', 4)
        command(f'item replace entity {victim} weapon.offhand with minecraft:air')
        time.sleep(1)
        kill('fall_after_block', 'survival', 'minecraft:fall')
        print('DEATH AND RESPAWN PASS')

        command('unknown ghost AshQuartz')
        command('execute if entity @a[tag=probe_victim,gamemode=spectator] run say CHECK_ghost_before_rejoin')
        wait('CHECK_ghost_before_rejoin', 4)
        # Save survival in vanilla player data so the reconnect also tests UnknownMod's persisted state.
        command('gamemode survival @a[tag=probe_victim]')
        command('execute if entity @a[tag=probe_victim,gamemode=survival] run say CHECK_forced_survival')
        wait('CHECK_forced_survival', 4)
        a.sock.shutdown(socket.SHUT_RDWR)
        a.sock.close()
        wait('lost connection:', 5)
        a = Viewer('AshQuartz', port)
        assert str(uuid.UUID(bytes=a.id)) == victim
        wait('logged in with entity id')
        command('execute if entity @a[tag=probe_victim,gamemode=spectator] run say CHECK_ghost_after_rejoin')
        wait('CHECK_ghost_after_rejoin', 5)
        command('unknown ghost AshQuartz')
        wait('Player restored', 5)
        command('execute if entity @a[tag=probe_victim,gamemode=survival] run say CHECK_ghost_restored')
        wait('CHECK_ghost_restored', 5)
        print('GHOST REJOIN PASS')
    finally:
        if proc.poll() is None:
            command('stop')
            proc.wait(timeout=30)


if __name__ == '__main__':
    run()
