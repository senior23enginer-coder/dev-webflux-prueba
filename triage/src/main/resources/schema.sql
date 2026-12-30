CREATE TABLE IF NOT EXISTS paciente (
    id uuid PRIMARY KEY,
    datos jsonb NOT NULL,
    nivel text NOT NULL,
    sla_minutos integer NOT NULL CHECK (sla_minutos > 0),
    estado text NOT NULL,
    escalado boolean NOT NULL DEFAULT false,
    fecha_registro timestamptz NOT NULL,
    desde_estado timestamptz NOT NULL,
    vence timestamptz NOT NULL,
    version bigint NOT NULL
);

CREATE INDEX IF NOT EXISTS paciente_pendiente_idx ON paciente (vence, id)
    WHERE estado = 'REGISTRADO' AND NOT escalado;
CREATE INDEX IF NOT EXISTS paciente_fecha_idx ON paciente (fecha_registro);

CREATE TABLE IF NOT EXISTS auditoria (
    orden bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    evento_id uuid NOT NULL UNIQUE,
    paciente_id uuid NOT NULL REFERENCES paciente (id),
    version bigint NOT NULL,
    ocurrido timestamptz NOT NULL,
    tipo text NOT NULL,
    nivel text NOT NULL,
    estado_anterior text,
    estado_nuevo text NOT NULL,
    escalado boolean NOT NULL,
    correlacion text NOT NULL,
    publicado boolean NOT NULL DEFAULT false,
    UNIQUE (paciente_id, version)
);

CREATE INDEX IF NOT EXISTS auditoria_pendiente_idx ON auditoria (orden) WHERE NOT publicado;
CREATE INDEX IF NOT EXISTS auditoria_consulta_idx ON auditoria (paciente_id, ocurrido)
    WHERE tipo = 'paciente_en_consulta';
CREATE INDEX IF NOT EXISTS auditoria_escalado_idx ON auditoria (orden)
    WHERE tipo = 'paciente_escalado';
