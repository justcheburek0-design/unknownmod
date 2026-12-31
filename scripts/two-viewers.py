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
        self.sock = socket.create_connection(('127.0.0.1', port), timeout=20)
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
                if packet == 44:
                    self.send(28, data)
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
                if packet in (24, 68, 69, 70, 82, 121):
                    self.events.append((packet, data))
        except Exception as exc:
            self.error = exc

    def profile(self, target, expected, listed):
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
        time.sleep(2)
        b.profile(a, 'JustPlayer', False)
        a.profile(a, a.name, False)
        print('TWO VIEWERS PASS')
        victim, attacker = str(uuid.UUID(bytes=a.id)), str(uuid.UUID(bytes=b.id))
        command(f'tag {victim} add probe_victim')
        command('gamerule minecraft:keep_inventory true')

        def kill(label, mode):
            a.events.clear()
            b.events.clear()
            command(f'damage {victim} 1000 minecraft:player_attack by {attacker}')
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
            assert any(b'death.attack.player' in data for data in messages), 'death notice missing'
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
        print('DEATH AND RESPAWN PASS')
    finally:
        if proc.poll() is None:
            command('stop')
            proc.wait(timeout=30)


if __name__ == '__main__':
    run()
