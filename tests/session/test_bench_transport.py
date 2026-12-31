"""Exercise the real HTTP parser with in-memory responses and no provider calls."""
from collections import Counter
from http.client import HTTPConnection, RemoteDisconnected
from io import BytesIO
import unittest
from unittest.mock import Mock, patch

import watch_bench as bench


def response(usage, extra=b''):
    body = bench.encode({'usage': usage}).encode()
    return BytesIO(b'HTTP/1.1 200 OK\r\n' + extra + b'Content-Length: %d\r\n\r\n' % len(body) + body)


class BenchTransport(unittest.TestCase):
    def setUp(self):
        self.meter = dict(attempts=0, usage=Counter(), unmetered=0)
        self.sock = Mock()
        conn = HTTPConnection('offline.invalid')
        conn.connect = lambda: setattr(conn, 'sock', self.sock)
        transport = patch.object(bench, 'HTTPSConnection', return_value=conn)
        transport.start()
        self.addCleanup(transport.stop)
        self.session = bench.StorySession()
        self.addCleanup(conn.close)

    def test_remote_close_drops_connection_and_missing_details_stay_unknown(self):
        first = {'total_tokens': 200, 'prompt_tokens_details': {'cached_tokens': 0},
                 'completion_tokens_details': {'reasoning_tokens': 40}}
        self.sock.makefile.side_effect = [response(first), response({}, b'Connection: close\r\n'), response({})]
        samples = []
        with patch.object(bench.time, 'monotonic', side_effect=[0, .125, .5, .75] * 3):
            for _ in range(3):
                _, usage = bench.complete({}, 'test', self.session, self.meter)
                samples.append((self.session.timing, usage))
        self.assertEqual([timing['reused'] for timing, _ in samples], [False, True, False])
        self.assertEqual(samples[0][0], dict(reused=False, upload_ms=125, headers_ms=500, complete_ms=750))
        self.assertEqual(samples[0][1], dict(total_tokens=200, cached_tokens=0, reasoning_tokens=40))
        self.assertEqual(samples[1][1], {})

    def test_dropped_response_never_replays_a_post(self):
        self.sock.makefile.side_effect = [response({}), BytesIO()]
        bench.complete({}, 'test', self.session, self.meter)
        with self.assertRaises(RemoteDisconnected):
            bench.complete({}, 'test', self.session, self.meter)
        self.assertEqual(self.meter['attempts'], 2)
        self.assertEqual(sum(args[0].startswith(b'POST ') for args, _ in self.sock.sendall.call_args_list), 2)
        self.assertIsNone(self.session.conn.sock)


if __name__ == '__main__':
    unittest.main()
