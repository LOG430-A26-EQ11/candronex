import unittest
from concurrent.futures import ThreadPoolExecutor
from token_shared import TokenCache


class TokenCacheTests(unittest.TestCase):
    def test_shared_and_controlled_renewal(self):
        now = [1000]
        calls = []
        def fetch():
            calls.append(1)
            return {'access_token': str(len(calls)), 'expires_in': 300}
        cache = TokenCache(fetch, lambda: now[0])
        with ThreadPoolExecutor(max_workers=12) as workers:
            self.assertEqual({x['access_token'] for x in workers.map(lambda _: cache.get(), range(30))}, {'1'})
            now[0] += 269
            self.assertEqual(cache.get()['access_token'], '1')
            now[0] += 1
            self.assertEqual({x['access_token'] for x in workers.map(lambda _: cache.get(), range(30))}, {'2'})
        self.assertEqual(len(calls), 2)

    def test_reject_short_lived(self):
        cache = TokenCache(lambda: {'access_token': 'x', 'expires_in': 10})
        with self.assertRaises(ValueError):
            cache.get()
