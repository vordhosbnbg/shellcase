"""Exercise the Ubuntu microphone client against synthetic frames only."""
import struct
from device_client import DeviceClientTest


def frame(payload):
    return struct.pack('!I', len(payload)) + payload


class MicClientTest(DeviceClientTest):
    command = 'shellcase-mic'
    variable = 'SHELLCASE_MIC_SOCKET'

    def test_device_info(self):
        for op in ('list', 'info', 'status'):
            child, peer = self.request(op.encode(), op)
            peer.sendall(b'OK\n{}\n')
            peer.close()
            self.assertEqual((b'{}\n', b''), child.communicate(timeout=3))
            self.assertEqual(0, child.returncode)

    def test_audio_and_meter_frames(self):
        for args, wire, payload in [
                ('record --duration 1', b'record 1 0 0', b'RIFF\x00\x01'),
                ('record --channels 2 --duration 60 --rate 44100', b'record 60 44100 2', b'\n\x00'),
                ('stream --rate 48000 --channels 1', b'stream 0 48000 1', bytes(range(256)) * 75),
                ('stream --duration 3600', b'stream 3600 0 0', b'\x00\xff'),
                ('levels', b'levels 0 100 text', b'100 ms  Peak -6.0 dBFS  RMS -10.0 dBFS\n'),
                ('levels --interval 500 --json --duration 3', b'levels 3 500 json', b'{"elapsed_ms":500}\n')]:
            child, peer = self.request(wire, *args.split())
            peer.sendall(b'OK\n' + frame(payload) * 2 + frame(b''))
            peer.close()
            self.assertEqual((payload * 2, b''), child.communicate(timeout=3))
            self.assertEqual(0, child.returncode)

    def test_refused_or_interrupted_stream(self):
        for reply, out in [(b'ERR Levels only\n', b''), (b'OK\n' + frame(b'abc'), b'abc'),
                           (b'OK\n' + frame(b'bad')[:-1], b''), (b'OK\n' + struct.pack('!I', 19201), b'')]:
            child, peer = self.request(b'stream 0 0 0', 'stream')
            peer.sendall(reply)
            peer.close()
            stdout, stderr = child.communicate(timeout=3)
            self.assertEqual(out, stdout)
            self.assertTrue(stderr)
            self.assertNotEqual(0, child.returncode)

    def test_invalid_commands_rejected_locally(self):
        for args in ('start', 'list --json', 'record', 'stream --json', 'stream --channels 3',
                     'record --duration 0', 'record --duration 3601', 'levels --interval 50',
                     'levels --interval 101', 'levels --json --json', 'levels --interval 5100',
                     'levels --channels 1', 'record --duration 1 --duration 2', 'stream --rate 48001',
                     'stream --rate 48000 --rate 48000', 'stream --device 1', 'stream --rate 12345'):
            child = self.launch(*args.split())
            child.communicate(timeout=3)
            self.assertEqual(2, child.returncode, args)
