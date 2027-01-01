"""Loopback audio routing test: Minecraft 26.1.2 / Simple Voice Chat 2.6.22.

Requires JDK 25 (JAVA_HOME), Python cryptography and libopus.so.0 on Linux.
Run without network egress, for example:
  unshare -n sh -c 'ip link set lo up && python3 scripts/voice-audio.py /path/to/voicetest'
The input fixture is copied to a temporary directory, never started in place.
For a fixture without .fabric/server, pass --fabric-loader-jar pointing to
the matching preinstalled Fabric server launcher JAR.
"""
import argparse
import ctypes as C
import importlib.util
import io
import os
import queue
import random
import shutil
import socket
import struct
import subprocess
import tempfile
import threading
import time
import uuid
from collections import Counter
from contextlib import ExitStack
from pathlib import Path

from cryptography.hazmat.primitives.ciphers.aead import AESGCM


spec = importlib.util.spec_from_file_location('two_viewers', Path(__file__).with_name('two-viewers.py'))
if spec is None or spec.loader is None:
    raise ImportError('cannot load two-viewers.py')
viewers = importlib.util.module_from_spec(spec)
spec.loader.exec_module(viewers)

# https://foresterisme.dev/docs/simple-voice-chat-protocol (wire format;
# packet layouts checked against SVC 2.6.22, compatibility version 20).
MIC, ENTITY, STATIC, LOCATION, AUTH, AUTH_ACK, PING, KEEPALIVE, CHECK, CHECK_ACK = range(1, 11)
FRAMES = 8
PCM_SAMPLES = 960  # 20 ms at 48 kHz


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def take(stream, size):
    data = stream.read(size)
    require(len(data) == size, 'truncated voice packet')
    return data


def byte_array(stream):
    return take(stream, viewers.number(stream))


class VoiceViewer(viewers.Viewer):
    def __init__(self, name, port, stack):
        self.secret_packets = queue.Queue()
        super().__init__(name, port)
        stack.callback(self.close_tcp)
        secret = self.secret_packets.get(timeout=15)
        key, udp_port, player, _, _, self.distance, self.keepalive_ms, groups = struct.unpack(
            '>16si16sBidI?', take(secret, 54))
        host = viewers.text(secret)
        require(player == self.id and udp_port == port and not host and not groups,
                'unexpected UDP endpoint, UUID or groups in voice handshake')
        self.cipher = AESGCM(key)
        self.udp = stack.enter_context(socket.socket(socket.AF_INET, socket.SOCK_DGRAM))
        self.udp.connect(('127.0.0.1', udp_port))
        self.udp.settimeout(0.5)
        self.exchange(bytes([AUTH]) + player + key, AUTH_ACK)
        self.exchange(bytes([CHECK]), CHECK_ACK)
        self.audio = queue.Queue()
        self.sequence = 0
        self.last_keepalive = time.monotonic()
        self.udp_error = None
        self.stopping = threading.Event()
        thread = threading.Thread(target=self.listen, daemon=True)
        thread.start()
        stack.callback(self.stop_udp, thread)
        print(f'AUTH {name} UDP={udp_port} range={self.distance:g} groups={groups}', flush=True)

    def close_tcp(self):
        try:
            self.sock.shutdown(socket.SHUT_RDWR)
        except OSError:
            pass
        self.stream.close()
        self.sock.close()

    def stop_udp(self, thread):
        self.stopping.set()
        thread.join()

    def recv(self):
        while True:
            packet, data = super().recv()
            if packet == 24:
                payload = io.BytesIO(data)
                if viewers.text(payload) == 'voicechat:secret':
                    self.secret_packets.put(payload)
                    continue
            return packet, data

    def send_udp(self, clear):
        nonce = os.urandom(12)
        encrypted = nonce + self.cipher.encrypt(nonce, clear, None)
        self.udp.send(b'\xff' + self.id + viewers.var(len(encrypted)) + encrypted)

    def recv_udp(self):
        stream = io.BytesIO(self.udp.recv(65535))
        require(take(stream, 1) == b'\xff', 'bad UDP voice header')
        encrypted = byte_array(stream)
        require(len(encrypted) >= 29 and not stream.read(1), 'bad UDP voice payload length')
        return self.cipher.decrypt(encrypted[:12], encrypted[12:], None)

    def exchange(self, request, ack):
        for _ in range(12):
            self.send_udp(request)
            try:
                packet = self.recv_udp()
            except socket.timeout:
                continue
            if packet == bytes([ack]):
                return
            if packet[0] in (PING, KEEPALIVE):
                self.send_udp(packet)
        raise TimeoutError(f'{self.name}: no UDP voice ACK {ack}')

    def listen(self):
        try:
            while not self.stopping.is_set():
                try:
                    packet = self.recv_udp()
                except socket.timeout:
                    continue
                kind = packet[0]
                if kind in (PING, KEEPALIVE):
                    self.send_udp(packet)
                    if kind == KEEPALIVE:
                        self.last_keepalive = time.monotonic()
                elif kind in (ENTITY, STATIC, LOCATION):
                    stream = io.BytesIO(packet[1:])
                    take(stream, 16)  # channel UUID
                    sender = take(stream, 16)
                    if kind == LOCATION:
                        take(stream, 24)  # xyz
                    audio = byte_array(stream)
                    seq, = struct.unpack('>q', take(stream, 8))
                    self.audio.put((sender, seq, kind, audio))
                else:
                    raise RuntimeError(f'unexpected UDP packet {kind}')
        except Exception as exc:
            self.udp_error = exc

    def healthy(self):
        require(self.error is None, f'{self.name}: Minecraft client error: {self.error!r}')
        require(self.udp_error is None, f'{self.name}: UDP client error: {self.udp_error!r}')
        require(time.monotonic() - self.last_keepalive < 3 * self.keepalive_ms / 1000,
                f'{self.name}: lost UDP voice keepalive')

    def transmit(self, frames):
        sent = {}
        for audio in frames:
            self.sequence += 1
            self.send_udp(bytes([MIC]) + viewers.var(len(audio)) + audio + struct.pack('>q?', self.sequence, False))
            sent[self.sequence] = audio
            time.sleep(0.02)
        return sent


def opus_noise():
    opus = C.CDLL('libopus.so.0')
    pcm_t = C.c_int16 * PCM_SAMPLES
    output = (C.c_ubyte * 1275)()
    opus.opus_encoder_create.argtypes = [C.c_int32, C.c_int, C.c_int, C.POINTER(C.c_int)]
    opus.opus_encoder_create.restype = C.c_void_p
    opus.opus_encode.argtypes = [C.c_void_p, C.POINTER(C.c_int16), C.c_int, C.POINTER(C.c_ubyte), C.c_int32]
    opus.opus_encoder_destroy.argtypes = [C.c_void_p]
    opus.opus_encoder_destroy.restype = None
    status = C.c_int()
    encoder = opus.opus_encoder_create(48000, 1, 2048, C.byref(status))  # OPUS_APPLICATION_VOIP
    require(encoder and status.value == 0, f'Opus init failed: {status.value}')
    rng = random.Random(26)
    try:
        frames = []
        for _ in range(FRAMES):
            pcm = pcm_t(*(rng.randint(-6000, 6000) for _ in range(PCM_SAMPLES)))
            size = opus.opus_encode(encoder, pcm, PCM_SAMPLES, output, len(output))
            require(size > 0, f'Opus encode failed: {size}')
            frames.append(bytes(output[:size]))
        return frames
    finally:
        opus.opus_encoder_destroy(encoder)


def verify_fixture(fixture):
    for path, required in (
        ('server.properties', {'server-ip=127.0.0.1', 'online-mode=false', 'enable-query=false',
                               'enable-rcon=false', 'management-server-enabled=false'}),
        ('config/voicechat/voicechat-server.properties',
         {'port=-1', 'bind_address=127.0.0.1', 'voice_host=', 'enable_groups=false',
          'spectator_interaction=false', 'spectator_player_possession=false'}),
    ):
        lines = (fixture / path).read_text().splitlines()
        for setting in required:
            key = setting.split('=')[0] + '='
            require([line for line in lines if line.startswith(key)] == [setting], f'{path}: expected {setting}')


class Server:
    def __init__(self, cwd, stack):
        with socket.socket() as tcp, socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as udp:
            tcp.bind(('127.0.0.1', 0))
            self.port = tcp.getsockname()[1]
            udp.bind(('127.0.0.1', self.port))
        self.proc = subprocess.Popen(
            [str(Path(os.environ['JAVA_HOME']).resolve() / 'bin/java'), '-Xmx1G',
             '-Dfabric.installer.server.gameJar=server.jar', '-jar', 'launcher.jar',
             'nogui', '--port', str(self.port), '--world', 'probe'],
            cwd=cwd, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
        stack.callback(self.stop)
        self.stdin, self.stdout = self.proc.stdin, self.proc.stdout
        assert self.stdin is not None and self.stdout is not None
        self.logs = queue.Queue()
        threading.Thread(target=self.read_logs, daemon=True).start()
        self.wait('Done (', 90)
        self.wait(f'Voice chat server started at 127.0.0.1:{self.port}', 15)

    def read_logs(self):
        assert self.stdout is not None
        for line in self.stdout:
            line = line.rstrip()
            self.logs.put(line)
            if any(key in line for key in ('Done (', 'voicechat]', 'Player made ghost:', 'Player restored:',
                                          'VOICE_CHECK_', ' ERROR]', 'Unknown or incomplete', 'Exception', 'Caused by:')):
                print(f'SERVER {line}', flush=True)
        self.logs.put(None)

    def wait(self, marker, timeout=15):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            try:
                line = self.logs.get(timeout=max(0, deadline - time.monotonic()))
            except queue.Empty:
                break
            require(line is not None, f'server exited before {marker!r}')
            if marker in line:
                return
        raise TimeoutError(f'missing server log: {marker}')

    def command(self, cmd):
        assert self.stdin is not None
        self.stdin.write(cmd + '\n')
        self.stdin.flush()

    def check_player(self, tag, mode, x, label):
        check = f'VOICE_CHECK_{label}_{tag}_{mode}_x{x}'
        self.command(f'execute if entity @a[tag={tag},gamemode={mode},x={x},y=-60,z=7,distance=..1] run say {check}')
        self.wait(check)

    def ghost(self, viewer, enabled):
        self.command(f'unknown ghost {viewer.name}')
        self.wait('Player made ghost:' if enabled else 'Player restored:')

    def stop(self):
        try:
            if self.proc.poll() is None:
                try:
                    self.command('stop')
                except BrokenPipeError:
                    pass
                try:
                    self.proc.wait(timeout=30)
                except subprocess.TimeoutExpired:
                    self.proc.kill()
                    self.proc.wait()
        finally:
            if self.stdin is not None:
                try:
                    self.stdin.close()
                except BrokenPipeError:
                    pass
            if self.stdout is not None:
                self.stdout.close()


def probe(label, source, target, frames, expected):
    for client in (source, target):
        client.healthy()
    sent = source.transmit(frames)
    received = {}
    deadline = time.monotonic() + 0.75
    while time.monotonic() < deadline:
        try:
            sender, seq, kind, audio = target.audio.get(timeout=max(0, deadline - time.monotonic()))
        except queue.Empty:
            break
        if sender == source.id and seq in sent:
            require(audio == sent[seq], f'{label}: mismatched Opus frame {seq}')
            received[seq] = kind
    for client in (source, target):
        client.healthy()
    ok = len(received) == (FRAMES if expected else 0)
    kinds = dict(sorted(Counter(received.values()).items()))
    print(f'{"PASS" if ok else "FAIL"} {label}: {len(received)}/{FRAMES} Opus; '
          f'expected={FRAMES if expected else 0}; packet_types={kinds}', flush=True)
    return ok


def run(server, stack, frames):
    server.command('difficulty peaceful')
    a = VoiceViewer('AshQuartz', server.port, stack)
    b = VoiceViewer('BirchLake', server.port, stack)
    for client, tag in ((a, 'probe_a'), (b, 'probe_b')):
        server.command(f'tag {uuid.UUID(bytes=client.id)} add {tag}')
    server.command('tp @a[tag=probe_a] 7 -60 7')
    outcomes = []

    def stage(label, x, a_mode, b_mode, expected):
        server.command(f'tp @a[tag=probe_b] {x} -60 7')
        server.check_player('probe_a', a_mode, 7, label)
        server.check_player('probe_b', b_mode, x, label)
        for source, target in ((a, b), (b, a)):
            outcomes.append(probe(f'{label} {source.name}->{target.name}', source, target, frames, expected))

    live, ghost = 'survival', 'spectator'
    far = 7 + max(256, int(max(a.distance, b.distance)) * 4)
    stage('live-near', 9, live, live, True)
    stage('live-far', far, live, live, False)
    server.ghost(a, True)
    stage('mixed-near', 9, ghost, live, False)
    stage('mixed-far', far, ghost, live, False)
    server.ghost(b, True)
    stage('ghost-near', 9, ghost, ghost, True)
    stage('ghost-far', far, ghost, ghost, False)
    server.ghost(a, False)
    server.ghost(b, False)
    stage('restored-near', 9, live, live, True)
    print(f'VOICE ROUTING {sum(outcomes)}/{len(outcomes)} PASS', flush=True)
    return 0 if all(outcomes) else 1


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('fixture', type=Path, help='offline, loopback-only Fabric server fixture directory')
    loader = Path('.fabric/server/fabric-loader-server-0.19.3-minecraft-26.1.2.jar')
    parser.add_argument('--fabric-loader-jar', type=Path, help=f'prepared offline launcher JAR ({loader.name})')
    parser.add_argument('--mod-jar', type=Path, help='replace UnknownMod only in the temporary fixture copy')
    args = parser.parse_args()
    loader_source = args.fabric_loader_jar or args.fixture / loader
    require(loader_source.is_file(), f'missing {loader_source}; provide --fabric-loader-jar')
    frames = opus_noise()
    with ExitStack() as stack:
        scratch = Path(stack.enter_context(tempfile.TemporaryDirectory(prefix='unknownmod-voice-')))
        for name in ('config', 'libraries', 'mods', 'versions'):
            shutil.copytree(args.fixture / name, scratch / name)
        if args.mod_jar:
            mods = list((scratch / 'mods').glob('unknownmod-*.jar'))
            require(len(mods) == 1, 'expected exactly one UnknownMod fixture JAR')
            shutil.copyfile(args.mod_jar, mods[0])
        for name in ('eula.txt', 'launcher.jar', 'server.jar', 'server.properties'):
            shutil.copy2(args.fixture / name, scratch / name)
        (scratch / loader.parent).mkdir(parents=True)
        shutil.copy2(loader_source, scratch / loader)
        verify_fixture(scratch)
        return run(Server(scratch, stack), stack, frames)


if __name__ == '__main__':
    raise SystemExit(main())
