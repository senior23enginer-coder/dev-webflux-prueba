"""Black-box checks against both services running in Docker Compose."""

import json
import os
import time
import unittest
import uuid
from datetime import datetime, timedelta, timezone
from urllib.error import HTTPError
from urllib.parse import urlencode
from urllib.request import Request, urlopen


TRIAGE = os.environ.get("TRIAGE_URL", "http://localhost:8081")
ASSISTANT = os.environ.get("ASISTENTE_URL", "http://localhost:8082")


def request_json(base_url, path, method="GET", data=None, authenticated=True):
    headers = {"X-API-Key": os.environ["APP_API_KEY"]} if authenticated else {}
    body = None
    if data is not None:
        headers["Content-Type"] = "application/json"
        body = json.dumps(data).encode()
    request = Request(base_url + path, data=body, headers=headers, method=method)
    try:
        response = urlopen(request, timeout=25)
    except HTTPError as exc:
        response = exc
    with response:
        content = response.read()
        return response.code, json.loads(content) if content else None


def patient_payload(heart_rate=72):
    return {
        "nombreCompleto": "Paciente ficticio",
        "edad": 30,
        "frecuenciaCardiaca": heart_rate,
        "presionSistolica": 120,
        "presionDiastolica": 80,
        "spo2": 98,
        "temperatura": 36.5,
        "dolor": 2,
        "gcs": 15,
        "quejaPrincipal": "Herida por cortar",
    }


def projection():
    code, status = request_json(ASSISTANT, "/asistente/estado-urgencias")
    if code != 200:
        raise AssertionError(f"Emergency status returned HTTP {code}")
    return status


class IntegrationTest(unittest.TestCase):
    def wait_for(self, condition, seconds=25):
        deadline = time.monotonic() + seconds
        while time.monotonic() < deadline:
            if condition():
                return
            time.sleep(0.5)
        self.fail(f"Condition not met within {seconds} seconds")

    def register(self, heart_rate=72):
        code, data = request_json(TRIAGE, "/triage/pacientes", "POST", patient_payload(heart_rate))
        self.assertEqual(code, 201, data)
        return data

    def test_flow_audit_report_and_projection(self):
        active_count = projection()["NO_URGENTE"]
        registered = self.register()
        path = f"/triage/pacientes/{registered['id']}"
        self.assertEqual(registered["nivel"], "NO_URGENTE")
        self.assertEqual(registered["estado"], "REGISTRADO")
        self.wait_for(lambda: projection()["NO_URGENTE"] == active_count + 1)
        code, data = request_json(TRIAGE, path)
        self.assertEqual(code, 200)
        self.assertEqual(data["datos"]["gcs"], 15)
        self.assertFalse(data["escalado"])
        self.assertGreaterEqual(data["segundosEstadoActual"], 0)

        code, _ = request_json(TRIAGE, path + "/estado", "PATCH", {"estado": "EN_CONSULTA"})
        self.assertEqual(code, 200)
        code, _ = request_json(TRIAGE, path + "/estado", "PATCH", {"estado": "ALTA"})
        self.assertEqual(code, 200)
        code, _ = request_json(TRIAGE, path + "/estado", "PATCH", {"estado": "EN_CONSULTA"})
        self.assertEqual(code, 409)
        self.wait_for(lambda: projection()["NO_URGENTE"] == active_count)

        direct_discharge = self.register()
        self.wait_for(lambda: projection()["NO_URGENTE"] == active_count + 1)
        code, _ = request_json(TRIAGE, f"/triage/pacientes/{direct_discharge['id']}/estado", "PATCH", {"estado": "ALTA"})
        self.assertEqual(code, 200)
        self.wait_for(lambda: projection()["NO_URGENTE"] == active_count)
        direct_registration_time = datetime.fromisoformat(direct_discharge["fechaRegistro"])
        direct_window = urlencode({
            "desde": (direct_registration_time - timedelta(milliseconds=1)).isoformat(),
            "hasta": (direct_registration_time + timedelta(milliseconds=1)).isoformat(),
        })
        code, buckets = request_json(TRIAGE, "/triage/reportes/operacion?" + direct_window)
        self.assertEqual(code, 200)
        self.assertEqual(len(buckets), 1)
        self.assertEqual(buckets[0]["totalRegistrados"], 1)
        self.assertIsNone(buckets[0]["esperaPromedioMinutos"])
        self.assertIsNone(buckets[0]["esperaP95Minutos"])

        registration_time = datetime.fromisoformat(registered["fechaRegistro"])
        query = urlencode({
            "desde": (registration_time - timedelta(milliseconds=1)).isoformat(),
            "hasta": (direct_registration_time + timedelta(milliseconds=1)).isoformat(),
        })
        code, rows = request_json(TRIAGE, "/triage/reportes/operacion?" + query)
        self.assertEqual(code, 200)
        self.assertTrue(any(row["porNivel"]["NO_URGENTE"] and row["esperaP95Minutos"] is not None
                            for row in rows), rows)
        for row in rows:
            self.assertEqual(row["totalRegistrados"], sum(row["porNivel"].values()))
            if row["esperaPromedioMinutos"] is not None:
                self.assertGreaterEqual(row["esperaP95Minutos"], 0)

    def test_authorization_and_validation(self):
        code, _ = request_json(TRIAGE, "/triage/pacientes", "POST", patient_payload(), authenticated=False)
        self.assertEqual(code, 401)
        code, data = request_json(TRIAGE, "/triage/pacientes", "POST", patient_payload(251))
        self.assertEqual(code, 400)
        self.assertIn("frecuenciaCardiaca", data["campos"])
        code, data = request_json(TRIAGE, "/triage/pacientes", "POST", patient_payload(250.9))
        self.assertEqual(code, 400, data)
        self.assertIn("frecuenciaCardiaca", data["campos"])
        invalid = patient_payload()
        invalid["presionDiastolica"] = invalid["presionSistolica"]
        code, data = request_json(TRIAGE, "/triage/pacientes", "POST", invalid)
        self.assertEqual(code, 400)
        self.assertIn("presionDiastolica", json.dumps(data, ensure_ascii=False))
        code, data = request_json(TRIAGE, f"/triage/pacientes/{uuid.uuid4()}")
        self.assertEqual(code, 404)
        self.assertEqual(data["detail"], "Paciente no encontrado")

    def test_public_swagger_documentation(self):
        for base_url, prefix, operation in (
            (TRIAGE, "/triage", "registerPatient"),
            (ASSISTANT, "/asistente", "consultProtocol"),
        ):
            docs = base_url + prefix + "/swagger-ui/"
            for name, fragment in (
                ("index.html", b'./swagger-initializer.js'),
                ("swagger-initializer.js", b'./openapi.yaml'),
                ("swagger-ui-bundle.js", b'SwaggerUIBundle'),
                ("swagger-ui.css", b'.swagger-ui'),
                ("openapi.yaml", operation.encode()),
            ):
                with self.subTest(prefix=prefix, file=name), urlopen(docs + name, timeout=15) as response:
                    self.assertEqual(response.status, 200)
                    self.assertIn(fragment, response.read())

    def test_rag_citations_and_abstention(self):
        cases = (
            ("¿Cuáles son las medidas iniciales ante una crisis hipertensiva?", "PROTO-001", "Medidas iniciales"),
            ("¿Cuándo se administra el primer antibiótico en sepsis?", "PROTO-002", "Acciones iniciales"),
            ("¿Qué dice el corpus sobre el nifedipino?", "PROTO-001", "Contraindicaciones"),
        )
        for question, protocol, section in cases:
            code, data = request_json(ASSISTANT, "/asistente/consulta", "POST", {"pregunta": question})
            self.assertEqual(code, 200, data)
            self.assertIn({"protocolo": protocol, "seccion": section}, data["fuentes"])
        code, data = request_json(ASSISTANT, "/asistente/consulta", "POST", {
            "pregunta": "¿Cuál es el tratamiento de primera línea para la diabetes tipo 2?",
        })
        self.assertEqual(code, 200)
        self.assertEqual(data, {"respuesta": "No existe protocolo disponible para la pregunta.", "fuentes": []})

    @unittest.skipUnless(os.environ.get("PROBAR_SLA") == "1", "Requires SLA_CRITICO=1 and PROBAR_SLA=1")
    def test_escalation_alert_and_reconnection(self):
        excluded = {}
        for status in ("EN_CONSULTA", "ALTA"):
            excluded_patient = self.register(130)
            excluded_path = f"/triage/pacientes/{excluded_patient['id']}"
            code, data = request_json(TRIAGE, excluded_path + "/estado", "PATCH", {"estado": status})
            self.assertEqual(code, 200, data)
            excluded[status] = excluded_path

        registered = self.register(130)
        self.assertEqual(registered["slaMinutos"], 1)
        patient_id = registered["id"]
        path = f"/triage/pacientes/{patient_id}"
        self.wait_for(lambda: request_json(TRIAGE, path)[1]["escalado"], seconds=80)
        for status, excluded_path in excluded.items():
            code, data = request_json(TRIAGE, excluded_path)
            self.assertEqual(code, 200)
            self.assertEqual(data["estado"], status)
            self.assertFalse(data["escalado"])

        request = Request(TRIAGE + "/triage/alertas/escalamientos",
                            headers={"X-API-Key": os.environ["APP_API_KEY"]})
        deadline = time.monotonic() + 15
        with urlopen(request, timeout=15) as response:
            while time.monotonic() < deadline:
                line = response.readline().decode()
                if line.startswith("data:"):
                    alert = json.loads(line.removeprefix("data:"))
                    if alert["pacienteId"] == patient_id:
                        break
            else:
                self.fail("No llegó la alerta del paciente escalado")
        self.assertGreater(alert["cursor"], 0)
        request.add_header("Last-Event-ID", str(alert["cursor"]))
        with self.assertRaises(TimeoutError):
            with urlopen(request, timeout=8) as response:
                while line := response.readline().decode():
                    if line.startswith("data:"):
                        repeated_alert = json.loads(line.removeprefix("data:"))
                        self.assertNotEqual(repeated_alert["pacienteId"], patient_id, repeated_alert)
        code, data = request_json(TRIAGE, path + "/estado", "PATCH", {"estado": "ALTA"})
        self.assertEqual(code, 200, data)
        self.assertTrue(data["escalado"])
        code, data = request_json(TRIAGE, excluded["EN_CONSULTA"] + "/estado", "PATCH", {"estado": "ALTA"})
        self.assertEqual(code, 200, data)


if __name__ == "__main__":
    unittest.main(verbosity=2)
