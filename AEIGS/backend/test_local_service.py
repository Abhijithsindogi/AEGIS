"""Integration contract tests; run only against a disposable LOCAL PostGIS-backed service."""
import datetime as dt
import json
import os
import unittest
import urllib.error
import urllib.request
import uuid

BASE = "http://127.0.0.1:" + str(int(os.environ.get("AEGIS_TEST_PORT", "18081")))


def call(method, path, token="", body=None):
    request = urllib.request.Request(BASE + path, method=method, headers={
        "Authorization": "Bearer " + token, "Content-Type": "application/json"},
        data=None if body is None else json.dumps(body).encode())
    try:
        with urllib.request.urlopen(request, timeout=10) as response:
            data = response.read()
            return response.status, json.loads(data) if data else None
    except urllib.error.HTTPError as error:
        return error.code, None


class Contract(unittest.TestCase):
    def setUp(self):
        self.tokens = []
        for _ in range(2):
            code, body = call("POST", "/v1/devices")
            self.assertEqual(code, 201)
            self.tokens.append(body["token"])

    def tearDown(self):
        for token in self.tokens:
            call("DELETE", "/v1/device", token)

    def test_private_sync_replay_and_consent(self):
        owner, member = self.tokens
        code, invitation = call("POST", "/v1/family/invite", owner)
        self.assertEqual(code, 200)
        self.assertEqual(call("POST", "/v1/family/join", member, invitation)[0], 204)
        eid = str(uuid.uuid4())
        path = "/v1/events/" + eid
        event = {"kind": "checkin", "description": "CONTROLLED LOCAL INTEGRATION TEST",
                 "observed": dt.datetime.now(dt.timezone.utc).isoformat(), "lat": None, "lon": None}
        self.assertEqual(call("PUT", path, body=event)[0], 401)
        first = call("PUT", path, owner, event)
        self.assertEqual(first, (200, {"id": eid, "state": "stored_by_server"}))
        self.assertEqual(first, call("PUT", path, owner, event))
        self.assertEqual(call("PUT", path, owner, dict(event, description="changed"))[0], 409)
        self.assertEqual(call("PUT", path, owner, dict(event, lat=99))[0], 400)
        self.assertEqual(len(call("GET", "/v1/family/checkins", member)[1]), 1)
        self.assertEqual(call("DELETE", "/v1/family", member)[0], 204)
        self.assertEqual(call("GET", "/v1/family/checkins", member)[1], [])
        self.assertEqual(call("GET", "/v1/family/checkins", owner)[1][0]["description"], event["description"])
        self.assertEqual(call("POST", "/v1/family/join", member, invitation)[0], 404)

    def test_private_report_not_shared_and_operator_auth(self):
        a, b = self.tokens
        code, invitation = call("POST", "/v1/family/invite", a)
        self.assertEqual(code, 200)
        self.assertEqual(call("POST", "/v1/family/join", b, invitation)[0], 204)
        event = {"kind": "report", "description": "SIMULATED report, no dispatch",
                 "observed": dt.datetime.now(dt.timezone.utc).isoformat(), "lat": 0, "lon": 0}
        self.assertEqual(call("PUT", "/v1/events/"+str(uuid.uuid4()), a, event)[0], 200)
        self.assertEqual(call("GET", "/v1/family/checkins", b)[1], [])
        road = {"verifiedClosed": True, "exposure": 1, "uncertainty": 0,
                "source": "LOCAL TEST ONLY", "observed": event["observed"],
                "expires": (dt.datetime.now(dt.timezone.utc)+dt.timedelta(hours=1)).isoformat()}
        self.assertEqual(call("PUT", "/v1/operations/roads/1", a, road)[0], 403)
        self.assertEqual(call("GET","/v1/operations/reports",b)[0],403)
        admin = os.environ.get("OPERATOR_TOKEN")
        if admin:
            self.assertEqual(call("PUT","/v1/operations/roads/1",admin,road)[0],204)
            self.assertTrue(call("GET","/v1/roads")[1]["observations"][0]["verified_closed"])
            code, queue = call("GET","/v1/operations/reports",admin)
            self.assertEqual(code,200)
            item = queue[0]
            self.assertEqual(call("PUT",f"/v1/operations/reports/{item['owner']}/{item['id']}",admin,{"decision":"duplicate"})[0],204)
            self.assertEqual(call("GET","/v1/operations/reports",admin)[1],[])


if __name__ == "__main__":
    unittest.main(verbosity=2)
