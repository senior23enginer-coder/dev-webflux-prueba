"""Pruebas de caja negra contra ambos servicios de Docker Compose."""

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
ASISTENTE = os.environ.get("ASISTENTE_URL", "http://localhost:8082")


def peticion(base, ruta, metodo="GET", datos=None, autenticada=True):
    cabeceras = {"X-API-Key": os.environ["APP_API_KEY"]} if autenticada else {}
    cuerpo = None
    if datos is not None:
        cabeceras["Content-Type"] = "application/json"
        cuerpo = json.dumps(datos).encode()
    solicitud = Request(base + ruta, data=cuerpo, headers=cabeceras, method=metodo)
    try:
        respuesta = urlopen(solicitud, timeout=25)
    except HTTPError as error:
        respuesta = error
    with respuesta:
        contenido = respuesta.read()
        return respuesta.code, json.loads(contenido) if contenido else None


def paciente(frecuencia=72):
    return {
        "nombreCompleto": "Paciente ficticio",
        "edad": 30,
        "frecuenciaCardiaca": frecuencia,
        "presionSistolica": 120,
        "presionDiastolica": 80,
        "spo2": 98,
        "temperatura": 36.5,
        "dolor": 2,
        "gcs": 15,
        "quejaPrincipal": "Herida por cortar",
    }


def proyeccion():
    codigo, estado = peticion(ASISTENTE, "/asistente/estado-urgencias")
    if codigo != 200:
        raise AssertionError(f"Estado de urgencias devolvió HTTP {codigo}")
    return estado


class Integracion(unittest.TestCase):
    def esperar(self, comprobar, segundos=25):
        limite = time.monotonic() + segundos
        while time.monotonic() < limite:
            if comprobar():
                return
            time.sleep(0.5)
        self.fail(f"No se cumplió la condición en {segundos} segundos")

    def crear(self, frecuencia=72):
        codigo, datos = peticion(TRIAGE, "/triage/pacientes", "POST", paciente(frecuencia))
        self.assertEqual(codigo, 201, datos)
        return datos

    def test_flujo_auditoria_reporte_y_proyeccion(self):
        activos = proyeccion()["NO_URGENTE"]
        antes = datetime.now(timezone.utc)
        registrado = self.crear()
        ruta = f"/triage/pacientes/{registrado['id']}"
        self.assertEqual(registrado["nivel"], "NO_URGENTE")
        self.assertEqual(registrado["estado"], "REGISTRADO")
        self.esperar(lambda: proyeccion()["NO_URGENTE"] == activos + 1)
        codigo, datos = peticion(TRIAGE, ruta)
        self.assertEqual(codigo, 200)
        self.assertEqual(datos["datos"]["gcs"], 15)
        self.assertFalse(datos["escalado"])
        self.assertGreaterEqual(datos["segundosEstadoActual"], 0)

        codigo, _ = peticion(TRIAGE, ruta + "/estado", "PATCH", {"estado": "EN_CONSULTA"})
        self.assertEqual(codigo, 200)
        codigo, _ = peticion(TRIAGE, ruta + "/estado", "PATCH", {"estado": "ALTA"})
        self.assertEqual(codigo, 200)
        codigo, _ = peticion(TRIAGE, ruta + "/estado", "PATCH", {"estado": "EN_CONSULTA"})
        self.assertEqual(codigo, 409)
        self.esperar(lambda: proyeccion()["NO_URGENTE"] == activos)

        directo = self.crear()
        self.esperar(lambda: proyeccion()["NO_URGENTE"] == activos + 1)
        codigo, _ = peticion(TRIAGE, f"/triage/pacientes/{directo['id']}/estado", "PATCH", {"estado": "ALTA"})
        self.assertEqual(codigo, 200)
        self.esperar(lambda: proyeccion()["NO_URGENTE"] == activos)
        fecha_directa = datetime.fromisoformat(directo["fechaRegistro"])
        ventana_directa = urlencode({
            "desde": (fecha_directa - timedelta(milliseconds=1)).isoformat(),
            "hasta": (fecha_directa + timedelta(milliseconds=1)).isoformat(),
        })
        codigo, horas = peticion(TRIAGE, "/triage/reportes/operacion?" + ventana_directa)
        self.assertEqual(codigo, 200)
        self.assertEqual(len(horas), 1)
        self.assertEqual(horas[0]["totalRegistrados"], 1)
        self.assertIsNone(horas[0]["esperaPromedioMinutos"])
        self.assertIsNone(horas[0]["esperaP95Minutos"])

        consulta = urlencode({
            "desde": (antes - timedelta(seconds=1)).isoformat(),
            "hasta": (datetime.now(timezone.utc) + timedelta(seconds=1)).isoformat(),
        })
        codigo, filas = peticion(TRIAGE, "/triage/reportes/operacion?" + consulta)
        self.assertEqual(codigo, 200)
        self.assertTrue(any(fila["porNivel"]["NO_URGENTE"] and fila["esperaP95Minutos"] is not None
                            for fila in filas), filas)
        for fila in filas:
            self.assertEqual(fila["totalRegistrados"], sum(fila["porNivel"].values()))
            if fila["esperaPromedioMinutos"] is not None:
                self.assertGreaterEqual(fila["esperaP95Minutos"], 0)

    def test_autorizacion_y_validacion(self):
        codigo, _ = peticion(TRIAGE, "/triage/pacientes", "POST", paciente(), autenticada=False)
        self.assertEqual(codigo, 401)
        codigo, datos = peticion(TRIAGE, "/triage/pacientes", "POST", paciente(251))
        self.assertEqual(codigo, 400)
        self.assertIn("frecuenciaCardiaca", datos["campos"])
        invalido = paciente()
        invalido["presionDiastolica"] = invalido["presionSistolica"]
        codigo, datos = peticion(TRIAGE, "/triage/pacientes", "POST", invalido)
        self.assertEqual(codigo, 400)
        self.assertIn("presionDiastolica", json.dumps(datos, ensure_ascii=False))
        codigo, datos = peticion(TRIAGE, f"/triage/pacientes/{uuid.uuid4()}")
        self.assertEqual(codigo, 404)
        self.assertEqual(datos["detail"], "Paciente no encontrado")

    def test_rag_citas_y_abstencion(self):
        casos = (
            ("¿Cuáles son las medidas iniciales ante una crisis hipertensiva?", "PROTO-001", "Medidas iniciales"),
            ("¿Cuándo se administra el primer antibiótico en sepsis?", "PROTO-002", "Acciones iniciales"),
        )
        for pregunta, protocolo, seccion in casos:
            codigo, datos = peticion(ASISTENTE, "/asistente/consulta", "POST", {"pregunta": pregunta})
            self.assertEqual(codigo, 200, datos)
            self.assertIn({"protocolo": protocolo, "seccion": seccion}, datos["fuentes"])
        codigo, datos = peticion(ASISTENTE, "/asistente/consulta", "POST", {
            "pregunta": "¿Cuál es el tratamiento de primera línea para la diabetes tipo 2?",
        })
        self.assertEqual(codigo, 200)
        self.assertEqual(datos, {"respuesta": "No existe protocolo disponible para la pregunta.", "fuentes": []})

    @unittest.skipUnless(os.environ.get("PROBAR_SLA") == "1", "Requiere SLA_CRITICO=1 y PROBAR_SLA=1")
    def test_escalamiento_alerta_y_reconexion(self):
        excluidos = {}
        for estado in ("EN_CONSULTA", "ALTA"):
            paciente_excluido = self.crear(130)
            ruta_excluida = f"/triage/pacientes/{paciente_excluido['id']}"
            codigo, datos = peticion(TRIAGE, ruta_excluida + "/estado", "PATCH", {"estado": estado})
            self.assertEqual(codigo, 200, datos)
            excluidos[estado] = ruta_excluida

        registrado = self.crear(130)
        self.assertEqual(registrado["slaMinutos"], 1)
        identificador = registrado["id"]
        ruta = f"/triage/pacientes/{identificador}"
        self.esperar(lambda: peticion(TRIAGE, ruta)[1]["escalado"], segundos=80)
        for estado, ruta_excluida in excluidos.items():
            codigo, datos = peticion(TRIAGE, ruta_excluida)
            self.assertEqual(codigo, 200)
            self.assertEqual(datos["estado"], estado)
            self.assertFalse(datos["escalado"])

        solicitud = Request(TRIAGE + "/triage/alertas/escalamientos",
                            headers={"X-API-Key": os.environ["APP_API_KEY"]})
        fecha_limite = time.monotonic() + 15
        with urlopen(solicitud, timeout=15) as respuesta:
            while time.monotonic() < fecha_limite:
                linea = respuesta.readline().decode()
                if linea.startswith("data:"):
                    alerta = json.loads(linea.removeprefix("data:"))
                    if alerta["pacienteId"] == identificador:
                        break
            else:
                self.fail("No llegó la alerta del paciente escalado")
        self.assertGreater(alerta["cursor"], 0)
        solicitud.add_header("Last-Event-ID", str(alerta["cursor"]))
        with self.assertRaises(TimeoutError):
            with urlopen(solicitud, timeout=8) as respuesta:
                while linea := respuesta.readline().decode():
                    if linea.startswith("data:"):
                        repetida = json.loads(linea.removeprefix("data:"))
                        self.assertNotEqual(repetida["pacienteId"], identificador, repetida)
        codigo, datos = peticion(TRIAGE, ruta + "/estado", "PATCH", {"estado": "ALTA"})
        self.assertEqual(codigo, 200, datos)
        self.assertTrue(datos["escalado"])
        codigo, datos = peticion(TRIAGE, excluidos["EN_CONSULTA"] + "/estado", "PATCH", {"estado": "ALTA"})
        self.assertEqual(codigo, 200, datos)


if __name__ == "__main__":
    unittest.main(verbosity=2)
