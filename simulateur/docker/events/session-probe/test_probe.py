"""Tests de la sonde sans Docker ni Kafka : python -m unittest test_probe.py"""
import unittest

from probe import SessionTracker

SLICES = {"dronecmd": {"sst": 2, "sd": "000001"}, "droneimg": {"sst": 1, "sd": "000002"}}
EST_CMD = ("10/28 13:02:05.123: [smf] INFO: UE SUPI[imsi-208930000000101] DNN[dronecmd] "
           "IPv4[10.45.0.2] IPv6[] (../src/smf/npcf-handler.c:586)")
EST_IMG = ("10/28 13:02:05.456: [smf] INFO: UE SUPI[imsi-208930000000101] DNN[droneimg] "
           "IPv4[10.46.0.2] IPv6[] (../src/smf/npcf-handler.c:586)")
REL_CMD = ("10/28 13:05:00.001: [smf] INFO: Removed Session: UE IMSI:[imsi-208930000000101] "
           "DNN:[dronecmd:1] IPv4:[10.45.0.2] IPv6:[] (../src/smf/context.c:1701)")
REL_IMG = ("10/28 13:05:00.002: [smf] INFO: Removed Session: UE IMSI:[imsi-208930000000101] "
           "DNN:[droneimg:2] IPv4:[10.46.0.2] IPv6:[] (../src/smf/context.c:1701)")


class SessionTrackerTest(unittest.TestCase):

    def test_premiere_session_active_le_drone(self):
        tracker = SessionTracker(SLICES)
        events = tracker.on_line(EST_CMD)
        self.assertEqual([e["event"] for e in events], ["PDU_SES_EST", "DRONE_ACTIVATED"])
        self.assertEqual(events[0]["snssai"], {"sst": 2, "sd": "000001"})
        self.assertEqual(events[0]["ueIpv4Addr"], "10.45.0.2")
        self.assertEqual(events[1]["activeDnns"], ["dronecmd"])

    def test_deuxieme_session_et_doublon(self):
        tracker = SessionTracker(SLICES)
        tracker.on_line(EST_CMD)
        self.assertEqual([e["event"] for e in tracker.on_line(EST_IMG)], ["PDU_SES_EST"])
        self.assertEqual(tracker.on_line(EST_IMG), [])

    def test_derniere_session_fermee_desactive_le_drone(self):
        tracker = SessionTracker(SLICES)
        tracker.on_line(EST_CMD)
        tracker.on_line(EST_IMG)
        self.assertEqual([e["event"] for e in tracker.on_line(REL_CMD)], ["PDU_SES_REL"])
        events = tracker.on_line(REL_IMG)
        self.assertEqual([e["event"] for e in events], ["PDU_SES_REL", "DRONE_DEACTIVATED"])
        self.assertEqual(events[0]["pduSessionId"], 2)
        self.assertEqual(tracker.snapshot(), {})

    def test_ancienne_fermeture_ne_retirera_pas_la_nouvelle_session(self):
        tracker = SessionTracker(SLICES)
        ancienne = tracker.on_line(EST_CMD)[0]
        recente = tracker.on_line(EST_CMD.replace("10.45.0.2", "10.45.0.3"))[0]
        self.assertNotEqual(ancienne["sessionId"], recente["sessionId"])
        self.assertNotIn("sessionId", tracker.on_line(REL_CMD)[0])
        self.assertEqual(tracker.snapshot()[recente["supi"]]["dronecmd"], "10.45.0.3")
        fermeture = tracker.on_line(REL_CMD.replace("10.45.0.2", "10.45.0.3"))[0]
        self.assertEqual(fermeture["sessionId"], recente["sessionId"])
        self.assertEqual(fermeture["sessionStartedAt"], recente["sessionStartedAt"])

    def test_ignore_les_autres_lignes_et_les_couleurs(self):
        tracker = SessionTracker(SLICES)
        self.assertEqual(tracker.on_line("[smf] INFO: [Added] Number of SMF-Sessions is now 1"), [])
        colored = "\x1b[32m" + EST_CMD + "\x1b[0m"
        self.assertEqual(tracker.on_line(colored)[0]["dnn"], "dronecmd")


class PublisherTest(unittest.TestCase):

    def test_sans_kafka_les_evenements_restent_sur_events(self):
        from probe import Publisher
        publisher = Publisher("kafka:19092", "pdu-session-events", "", resolve=lambda server: False)
        publisher.publish({"event": "PDU_SES_EST", "supi": "imsi-208930000000101", "dnn": "dronecmd"})
        self.assertIsNone(publisher.producer)
        self.assertEqual(["PDU_SES_EST"], [e["event"] for e in publisher.latest("imsi-208930000000101")])

    def test_kafka_absent_n_est_reessaye_qu_apres_le_delai(self):
        from probe import Publisher
        tries = []
        publisher = Publisher("kafka:19092", "t", "", resolve=lambda server: tries.append(server) or False)
        publisher.publish({"event": "PDU_SES_REL", "supi": "imsi-1"})
        publisher.publish({"event": "PDU_SES_REL", "supi": "imsi-1"})
        self.assertEqual(["kafka:19092"], tries)


if __name__ == "__main__":
    unittest.main()
