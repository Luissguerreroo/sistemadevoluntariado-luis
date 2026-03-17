package com.sistemadevoluntariado.service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.sistemadevoluntariado.entity.Donacion;
import com.sistemadevoluntariado.entity.MovimientoFinanciero;
import com.sistemadevoluntariado.repository.DonacionRepository;
import com.sistemadevoluntariado.repository.InventarioRepository;
import com.sistemadevoluntariado.repository.TesoreriaRepository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

@Service
public class DonacionService {

    private static final Logger logger = Logger.getLogger(DonacionService.class.getName());

    @Autowired
    private DonacionRepository donacionRepository;

    @Autowired
    private TesoreriaRepository tesoreriaRepository;

    @Autowired
    private InventarioRepository inventarioRepository;

    @PersistenceContext
    private EntityManager em;

    @Transactional(readOnly = true, noRollbackFor = Exception.class)
    public List<Donacion> listarTodos() {
        return donacionRepository.listar();
    }

    @Transactional(readOnly = true, noRollbackFor = Exception.class)
    public Donacion obtenerPorId(int id) {
        return donacionRepository.obtenerPorId(id);
    }

    /**
     * Lista las donaciones vinculadas a una actividad específica con datos del donante.
     */
    @SuppressWarnings("unchecked")
    @Transactional(readOnly = true, noRollbackFor = Exception.class)
    public List<Map<String, Object>> listarPorActividad(int idActividad) {
        try {
            List<Object[]> rows = em.createNativeQuery(
                "SELECT d.id_donacion, d.cantidad, d.descripcion, d.id_tipo_donacion, " +
                "       td.nombre AS tipo_nombre, d.subtipo_donacion, d.estado, d.registrado_en, " +
                "       COALESCE(dt.nombre, 'ANÓNIMO') AS donante_nombre, " +
                "       COALESCE(dt.tipo, '') AS donante_tipo, " +
                "       COALESCE(dt.dni, '') AS donante_dni, " +
                "       COALESCE(dt.ruc, '') AS donante_ruc " +
                "FROM donacion d " +
                "JOIN tipo_donacion td ON td.id_tipo_donacion = d.id_tipo_donacion " +
                "LEFT JOIN donacion_donante dd ON dd.id_donacion = d.id_donacion " +
                "LEFT JOIN donante dt ON dt.id_donante = dd.id_donante " +
                "WHERE d.id_actividad = ?1 " +
                "ORDER BY d.registrado_en DESC")
                .setParameter(1, idActividad)
                .getResultList();

            List<Map<String, Object>> result = new java.util.ArrayList<>();
            for (Object[] row : rows) {
                Map<String, Object> m = new java.util.LinkedHashMap<>();
                m.put("idDonacion",    row[0]);
                m.put("cantidad",      row[1]);
                m.put("descripcion",   row[2]);
                m.put("tipoId",        row[3]);
                m.put("tipoNombre",    row[4]);
                m.put("subtipo",       row[5]);
                String est = row[6] != null ? row[6].toString().trim() : "";
                m.put("estado",        est.isEmpty() || est.equalsIgnoreCase("PENDIENTE") ? "PENDIENTE"
                                        : est.equalsIgnoreCase("ACTIVO") ? "CONFIRMADO" : est.toUpperCase());
                m.put("fecha",         row[7]);
                m.put("donante",       row[8]);
                m.put("donanteTipo",   row[9]);
                m.put("donanteDni",    row[10]);
                m.put("donanteRuc",    row[11]);
                result.add(m);
            }
            return result;
        } catch (Exception e) {
            logger.log(Level.WARNING, "Error al listar donaciones por actividad", e);
            return new java.util.ArrayList<>();
        }
    }
     
    @SuppressWarnings("unchecked")
    @Transactional(readOnly = true, noRollbackFor = Exception.class)
    public List<Map<String, Object>> buscarDonantes(String termino) {
        List<Map<String, Object>> resultado = new ArrayList<>();
        if (termino == null || termino.trim().isEmpty()) return resultado;
        String t = termino.trim();
        try {
            List<Object[]> rows = em.createNativeQuery(
                "SELECT id_donante, tipo, nombre, correo, telefono, dni, ruc " +
                "FROM donante " +
                "WHERE LOWER(nombre) LIKE LOWER(CONCAT('%', ?1, '%')) " +
                "   OR dni = ?2 " +
                "   OR ruc = ?2 " +
                "   OR telefono = ?2 " +
                "ORDER BY nombre ASC LIMIT 10")
                .setParameter(1, t)
                .setParameter(2, t)
                .getResultList();
            for (Object[] row : rows) {
                Map<String, Object> m = new HashMap<>();
                m.put("idDonante", row[0]);
                m.put("tipo", row[1] != null ? row[1].toString() : "Persona");
                m.put("nombre", row[2] != null ? row[2].toString() : "");
                m.put("correo", row[3] != null ? row[3].toString() : "");
                m.put("telefono", row[4] != null ? row[4].toString() : "");
                m.put("dni", row[5] != null ? row[5].toString() : "");
                m.put("ruc", row[6] != null ? row[6].toString() : "");
                resultado.add(m);
            }
        } catch (Exception e) {
            logger.log(Level.WARNING, "Error al buscar donantes", e);
        }
        return resultado;
    }

    @Transactional(noRollbackFor = Exception.class)
    public boolean guardar(Donacion d) {
        try {
            boolean ok = donacionRepository.guardar(d);
            // Limpiar contexto de Hibernate (el SP hizo COMMIT interno)
            try { em.clear(); } catch (Exception ignored) {}
            // Solo registrar en tesorería si la donación queda CONFIRMADA (el SP crea como PENDIENTE)
            if (ok && d.getIdTipoDonacion() == 1 && d.getIdDonacion() > 0
                    && "CONFIRMADO".equalsIgnoreCase(d.getEstado())) {
                try {
                    registrarIngresoTesoreria(d.getIdDonacion(), d, d.getIdUsuarioRegistro());
                } catch (Exception te) {
                    logger.log(Level.WARNING,
                            "Error al registrar ingreso en tesorería para donación #" + d.getIdDonacion(), te);
                }
            }
            // Fallback: algunos SP no realizan integración de inventario aunque quede confirmada.
            if (ok && d.getIdTipoDonacion() == 2 && d.getIdDonacion() > 0) {
                try {
                    registrarEntradaInventarioSiConfirmada(d.getIdDonacion(), d.getIdUsuarioRegistro());
                } catch (Exception ie) {
                    logger.log(Level.WARNING,
                            "Error en fallback de inventario para donación en especie #" + d.getIdDonacion(), ie);
                }
            }
            return ok;
        } catch (Exception e) {
            logger.log(Level.SEVERE, "Error al guardar donacion en servicio", e);
            return false;
        }
    }

    @Transactional(noRollbackFor = Exception.class)
    public boolean actualizar(Donacion d) {
        return donacionRepository.actualizar(d);
    }

    @Transactional(noRollbackFor = Exception.class)
    public boolean actualizarDetalleEspecie(int idDonacion, double cantidad, String descripcion) {
        return donacionRepository.actualizarDetalleEspecie(idDonacion, cantidad, descripcion);
    }

    @Transactional(noRollbackFor = Exception.class)
    public boolean anular(int idDonacion, int idUsuario, String motivo) {
        boolean ok = donacionRepository.anular(idDonacion, idUsuario, motivo);
        if (ok) {
            eliminarMovimientoTesoreria(idDonacion);
        }
        return ok;
    }

    @Transactional(noRollbackFor = Exception.class)
    public boolean cambiarEstado(int idDonacion, String estado) {
        return donacionRepository.cambiarEstado(idDonacion, estado);
    }

    /**
     * Ejecutar la integración Tesorería/Inventario DESPUÉS de cambiar el estado.
     * Se ejecuta en transacción SEPARADA para que un fallo aquí NO revierta
     * el cambio de estado ya comiteado.
     */
    @Transactional(noRollbackFor = Exception.class)
    public void ejecutarIntegracionPostCambio(Donacion antes, int idDonacion, String estado, int idUsuario) {
        if (antes == null) return;
        try {
            // Si pasa a CONFIRMADO y es monetaria → registrar ingreso en Tesorería
            if ("CONFIRMADO".equalsIgnoreCase(estado) && antes.getIdTipoDonacion() == 1) {
                registrarIngresoTesoreria(idDonacion, antes, idUsuario);
            }

            // Si pasa a CONFIRMADO y es en especie → registrar entrada en inventario
            if ("CONFIRMADO".equalsIgnoreCase(estado) && antes.getIdTipoDonacion() == 2
                    && antes.getIdItem() != null && antes.getIdItem() > 0) {
                double cantidad = antes.getCantidadItem() != null ? antes.getCantidadItem() : antes.getCantidad();
                inventarioRepository.registrarMovimiento(
                        antes.getIdItem(), "ENTRADA", "DONACION", cantidad,
                        "Donación en especie #" + idDonacion
                                + (antes.getDescripcion() != null ? " - " + antes.getDescripcion() : ""),
                        idUsuario);
            }

            // Si pasa a ANULADO/RECHAZADO → eliminar movimiento Tesorería
            if (("ANULADO".equalsIgnoreCase(estado) || "RECHAZADO".equalsIgnoreCase(estado))
                    && antes.getIdTipoDonacion() == 1) {
                eliminarMovimientoTesoreria(idDonacion);
            }

            // Si pasa a ANULADO/RECHAZADO en especie y estaba CONFIRMADO → registrar salida
            if (("ANULADO".equalsIgnoreCase(estado) || "RECHAZADO".equalsIgnoreCase(estado))
                    && antes.getIdTipoDonacion() == 2
                    && antes.getIdItem() != null && antes.getIdItem() > 0
                    && "CONFIRMADO".equalsIgnoreCase(antes.getEstado())) {
                double cantidad = antes.getCantidadItem() != null ? antes.getCantidadItem() : antes.getCantidad();
                inventarioRepository.registrarMovimiento(
                        antes.getIdItem(), "SALIDA", "ANULACION", cantidad,
                        "Reversión donación #" + idDonacion,
                        idUsuario);
            }
        } catch (Exception e) {
            logger.log(Level.SEVERE, "Error en integración Tesorería/Inventario (estado ya fue actualizado)", e);
        }
    }

    /**
     * Actualizar donación y sincronizar movimiento de Tesorería si aplica.
     */
    @Transactional(noRollbackFor = Exception.class)
    public boolean actualizarConTesoreria(Donacion d, Donacion actual) {
        boolean especiePendiente = actual.getIdTipoDonacion() == 2 && "PENDIENTE".equalsIgnoreCase(actual.getEstado());
        boolean ok = especiePendiente
                ? donacionRepository.actualizarPendienteEspecie(d)
                : donacionRepository.actualizar(d);


        // Si fue donación monetaria, actualizar movimiento en Tesorería
        if (ok && actual.getIdTipoDonacion() == 1) {
            actualizarMovimientoTesoreria(d, actual);
        }

        return ok;
    }

    // ── Métodos privados de integración ──

    private void registrarIngresoTesoreria(int idDonacion, Donacion antes, int idUsuario) {
        try {
            // Verificar duplicado
            Number count = (Number) em.createNativeQuery(
                    "SELECT COUNT(*) FROM movimiento_financiero WHERE descripcion LIKE :patron")
                    .setParameter("patron", "%Donacion #" + idDonacion + "%")
                    .getSingleResult();
            if (count != null && count.intValue() > 0) {
                logger.info("Movimiento tesorería ya existe para donación #" + idDonacion);
                return;
            }

            String desc = "Donación" + (antes.getDescripcion() != null && !antes.getDescripcion().isEmpty()
                    ? ": " + antes.getDescripcion()
                    : "") + " (Donacion #" + idDonacion + ")";
            String comprobante = resolverComprobante(antes, idDonacion);
            double monto = antes.getCantidad() != null ? antes.getCantidad() : 0d;

            // Usar procedimiento almacenado sp_registrarMovimiento
            em.createNativeQuery("CALL sp_registrarMovimiento(?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)")
                    .setParameter(1, "INGRESO")
                    .setParameter(2, monto)
                    .setParameter(3, desc)
                    .setParameter(4, "Donaciones")
                    .setParameter(5, comprobante)
                    .setParameter(6, java.sql.Date.valueOf(LocalDate.now()))
                    .setParameter(7, antes.getIdActividad())
                    .setParameter(8, idUsuario)
                    .getResultList();
            logger.info("✓ Ingreso tesorería registrado via SP para donación #" + idDonacion + " monto=" + monto);
        } catch (Exception e) {
            logger.log(Level.SEVERE, "Error al registrar ingreso tesorería para donación #" + idDonacion, e);
        }
    }

    private void eliminarMovimientoTesoreria(int idDonacion) {
        try {
            List<MovimientoFinanciero> listado = tesoreriaRepository.filtrar("INGRESO", "Donaciones", null, null, null);
            for (MovimientoFinanciero mv : listado) {
                if (mv.getDescripcion() != null && mv.getDescripcion().contains("Donacion #" + idDonacion)) {
                    tesoreriaRepository.deleteById(mv.getIdMovimiento());
                    break;
                }
            }
        } catch (Exception e) {
            logger.log(Level.WARNING, "Error al eliminar movimiento tesorerÃ­a", e);
        }
    }

    private void actualizarMovimientoTesoreria(Donacion d, Donacion actual) {
        try {
            List<MovimientoFinanciero> listado = tesoreriaRepository.filtrar("INGRESO", "Donaciones", null, null, null);
            for (MovimientoFinanciero mv : listado) {
                if (mv.getDescripcion() != null && mv.getDescripcion().contains("Donacion #" + d.getIdDonacion())) {
                    mv.setMonto(d.getCantidad() != null ? d.getCantidad() : mv.getMonto());
                    mv.setDescripcion("Donacion" + (d.getDescripcion() != null && !d.getDescripcion().isEmpty()
                            ? ": " + d.getDescripcion()
                            : "") + " (Donacion #" + d.getIdDonacion() + ")");
                    mv.setCategoria("Donaciones");
                    mv.setIdActividad(d.getIdActividad());
                    mv.setComprobante(resolverComprobante(d, d.getIdDonacion()));
                    tesoreriaRepository.save(mv);
                    break;
                }
            }
        } catch (Exception e) {
            logger.log(Level.WARNING, "Error al actualizar movimiento tesorerÃ­a", e);
        }
    }

    private String resolverComprobante(Donacion d, int idDonacion) {
        String tipoDon = d.getTipoDonante() != null ? d.getTipoDonante().toUpperCase() : null;
        if (d.isDonacionAnonima() || tipoDon == null || "PERSONA".equals(tipoDon)) {
            return "BOLETA-" + idDonacion;
        } else if ("EMPRESA".equals(tipoDon) || "GRUPO".equals(tipoDon)) {
            return (d.getRucDonante() != null && !d.getRucDonante().isEmpty()) ? d.getRucDonante() : null;
        }
        return null;
    }

    private void registrarEntradaInventarioSiConfirmada(int idDonacion, int idUsuario) {
        Donacion actual = donacionRepository.obtenerPorId(idDonacion);
        if (actual == null || actual.getIdItem() == null || actual.getIdItem() <= 0) {
            return;
        }

        String estado = actual.getEstado() != null ? actual.getEstado().toUpperCase() : "";
        if (!"CONFIRMADO".equals(estado) && !"ACTIVO".equals(estado)) {
            return;
        }

        Number count = (Number) em.createNativeQuery(
                "SELECT COUNT(*) FROM inventario_movimiento " +
                        "WHERE id_referencia = ?1 AND tabla_referencia = 'donacion' AND tipo_movimiento = 'ENTRADA'")
                .setParameter(1, idDonacion)
                .getSingleResult();
        if (count != null && count.intValue() > 0) {
            return;
        }

        double cantidad = actual.getCantidadItem() != null ? actual.getCantidadItem() : actual.getCantidad();
        inventarioRepository.registrarMovimiento(
                actual.getIdItem(),
                "ENTRADA",
                "DONACION",
                cantidad,
                "Donación en especie #" + idDonacion
                        + (actual.getDescripcion() != null ? " - " + actual.getDescripcion() : ""),
                idUsuario);
    }

    /**
     * Sincroniza donaciones monetarias confirmadas que no tengan movimiento en tesorería.
     * Usa procedimiento almacenado sp_sincronizar_donaciones_tesoreria.
     */
    @SuppressWarnings("unchecked")
    @Transactional(noRollbackFor = Exception.class)
    public int sincronizarDonacionesConTesoreria() {
        int sincronizadas = 0;
        try {
            List<?> result = em.createNativeQuery("CALL sp_sincronizar_donaciones_tesoreria()")
                    .getResultList();
            if (!result.isEmpty()) {
                Object first = result.get(0);
                if (first instanceof Number) {
                    sincronizadas = ((Number) first).intValue();
                } else if (first instanceof Object[]) {
                    sincronizadas = ((Number) ((Object[]) first)[0]).intValue();
                }
            }
            if (sincronizadas > 0) {
                logger.info("✓ SP sincronizó " + sincronizadas + " donaciones con tesorería");
            }
        } catch (Exception e) {
            logger.log(Level.SEVERE, "Error al sincronizar donaciones con tesorería via SP", e);
        }
        return sincronizadas;
    }
}
