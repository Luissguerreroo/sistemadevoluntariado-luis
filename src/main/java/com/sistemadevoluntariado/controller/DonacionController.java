package com.sistemadevoluntariado.controller;

import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import com.sistemadevoluntariado.entity.Actividad;
import com.sistemadevoluntariado.entity.Donacion;
import com.sistemadevoluntariado.entity.InventarioItem;
import com.sistemadevoluntariado.entity.Usuario;
import com.sistemadevoluntariado.service.ActividadService;
import com.sistemadevoluntariado.service.DonacionService;
import com.sistemadevoluntariado.service.InventarioService;

import jakarta.servlet.http.HttpSession;

@Controller
@RequestMapping("/donaciones")
public class DonacionController {

    @Autowired
    private DonacionService donacionService;

    @Autowired
    private ActividadService actividadService;

    @Autowired
    private InventarioService inventarioService;

    /* ------------------------------------------------- */
    @GetMapping
    public String vista(Model model, HttpSession session) {
        Usuario user = (Usuario) session.getAttribute("usuarioLogeado");
        if (user == null)
            return "redirect:/login";

        String donacionError = (String) session.getAttribute("donacionError");
        if (donacionError != null) {
            model.addAttribute("donacionError", donacionError);
            session.removeAttribute("donacionError");
        }

        model.addAttribute("page", "donaciones");
        model.addAttribute("donaciones", donacionService.listarTodos());
        model.addAttribute("usuario", user);
        return "views/donaciones/donaciones";
    }

    /* ------------------------------------------------- */
    @GetMapping(params = "accion=actividades")
    @ResponseBody
    public List<Actividad> listarActividades() {
        return actividadService.obtenerActividadesActivas();
    }

    /* ------------------------------------------------- */
    @GetMapping(params = "accion=obtener")
    @ResponseBody
    public Object obtener(@RequestParam int id) {
        Donacion d = donacionService.obtenerPorId(id);
        if (d == null)
            return Map.of("ok", false, "message", "Donacion no encontrada");
        return d;
    }

    /* ------------------------------------------------------------ */
    @GetMapping(params = "accion=buscarDonante")
    @ResponseBody
    public List<Map<String, Object>> buscarDonante(@RequestParam String q) {
        return donacionService.buscarDonantes(q);
    }

    /* ------------------------------------------------------------ */
    @PostMapping
    public String crear(HttpSession session,
            @RequestParam double cantidad,
            @RequestParam(required = false) String descripcion,
            @RequestParam int tipoDonacion,
            @RequestParam(required = false) String subtipoDonacion,
            @RequestParam int actividad,
            @RequestParam(required = false, defaultValue = "0") String donacionAnonima,
            @RequestParam(required = false) String tipoDonante,
            @RequestParam(required = false) String nombreDonante,
            @RequestParam(required = false) String correoDonante,
            @RequestParam(required = false) String telefonoDonante,
            @RequestParam(required = false) String rucDonante,
            @RequestParam(required = false) String dniDonante,
            @RequestParam(required = false) Integer idItem,
            @RequestParam(required = false) String accion) {
        // Si viene con un accion inesperado (ni vacÃ­o ni "registrar"), redirigir
        if (accion != null && !accion.isEmpty() && !"registrar".equalsIgnoreCase(accion)) {
            return "redirect:/donaciones";
        }

        Usuario user = (Usuario) session.getAttribute("usuarioLogeado");
        if (user == null)
            return "redirect:/login";

        Donacion d = new Donacion();
        try {
            if (cantidad <= 0)
                return "redirect:/donaciones";

            d.setCantidad(cantidad);
            d.setDescripcion(descripcion);
            d.setIdTipoDonacion(tipoDonacion);
            d.setSubtipoDonacion(trim(subtipoDonacion));
            d.setIdActividad(actividad);
            d.setIdUsuarioRegistro(user.getIdUsuario());
            boolean anonima = "1".equals(donacionAnonima);
            d.setDonacionAnonima(anonima);

            if (!anonima) {
                d.setTipoDonante(trim(tipoDonante));
                d.setNombreDonante(trim(nombreDonante));
                d.setCorreoDonante(trim(correoDonante));
                d.setTelefonoDonante(trim(telefonoDonante));
                d.setDniDonante(trim(dniDonante));
                d.setRucDonante(trim(rucDonante));

                String tipoVal = d.getTipoDonante() != null ? d.getTipoDonante().toUpperCase() : "PERSONA";
                if ("PERSONA".equals(tipoVal)) {
                    if (isBlank(d.getNombreDonante())) {
                        session.setAttribute("donacionError", "Debe ingresar el nombre del donante (persona).");
                        return "redirect:/donaciones";
                    }
                    if (isBlank(d.getCorreoDonante()) && isBlank(d.getTelefonoDonante())) {
                        session.setAttribute("donacionError",
                                "Para persona: ingresa al menos correo o telÃ©fono del donante.");
                        return "redirect:/donaciones";
                    }
                } else if ("EMPRESA".equals(tipoVal) || "GRUPO".equals(tipoVal)) {
                    if (isBlank(d.getRucDonante())) {
                        session.setAttribute("donacionError", "Para empresa/grupo es obligatorio el RUC.");
                        return "redirect:/donaciones";
                    }
                    if (isBlank(d.getNombreDonante())) {
                        session.setAttribute("donacionError",
                                "Debe ingresar la razón social del donante (empresa/grupo).");
                        return "redirect:/donaciones";
                    }
                }
            }

            if (tipoDonacion == 2) {
                if (idItem == null || idItem <= 0) {
                    session.setAttribute("donacionError",
                            "Para donaciones en especie debes seleccionar un Ã­tem existente.");
                    return "redirect:/donaciones";
                }
                InventarioItem itm = inventarioService.obtenerPorId(idItem);
                if (itm == null || !"ACTIVO".equalsIgnoreCase(itm.getEstado())) {
                    session.setAttribute("donacionError", "El Ã­tem seleccionado no existe o no estÃ¡ activo.");
                    return "redirect:/donaciones";
                }
                d.setIdItem(idItem);
            }

            boolean guardado = donacionService.guardar(d);
            if (!guardado) {
                session.setAttribute("donacionError", "Error al registrar la donacion. Intente nuevamente.");
            }
        } catch (Exception e) {
            // El SP hace COMMIT interno, así que la donación puede estar guardada
            // aunque la transacción de Hibernate falle (ej: integración con Tesorería)
            if (d.getIdDonacion() > 0) {
                java.util.logging.Logger.getLogger(getClass().getName()).log(java.util.logging.Level.WARNING,
                        "Donación #" + d.getIdDonacion() + " guardada OK, pero hubo error en integración post-registro",
                        e);
            } else {
                java.util.logging.Logger.getLogger(getClass().getName()).log(java.util.logging.Level.SEVERE,
                        "Error inesperado al registrar donación", e);
                session.setAttribute("donacionError", "Error inesperado al registrar la donación. Intente nuevamente.");
            }
        }
        return "redirect:/donaciones";
    }

    /* ------------------------------------------------- */
    @PostMapping(params = "accion=anular")
    @ResponseBody
    public Map<String, Object> anular(@RequestParam int idDonacion,
            @RequestParam(required = false, defaultValue = "Anulacion manual") String motivo,
            HttpSession session) {
        Usuario user = (Usuario) session.getAttribute("usuarioLogeado");
        if (user == null)
            return Map.of("ok", false, "message", "No autorizado");
        boolean ok = donacionService.anular(idDonacion, user.getIdUsuario(), motivo);
        return Map.of("ok", ok, "message", ok ? "Donacion anulada" : "No se pudo anular la donacion");
    }

    /* ------------------------------------------------- */
    @PostMapping(params = "accion=editar")
    public String editar(HttpSession session,
            @RequestParam int idDonacion,
            @RequestParam(required = false) Double cantidad,
            @RequestParam(required = false) String descripcion,
            @RequestParam(required = false) String subtipoDonacion,
            @RequestParam(required = false) Integer actividad,
            @RequestParam(required = false, defaultValue = "0") String donacionAnonima,
            @RequestParam(required = false) String tipoDonante,
            @RequestParam(required = false) String dniDonante,
            @RequestParam(required = false) String nombreDonante,
            @RequestParam(required = false) String correoDonante,
            @RequestParam(required = false) String telefonoDonante,
            @RequestParam(required = false) String rucDonante,
            @RequestParam(required = false) String motivoEdicion) {
        Usuario user = (Usuario) session.getAttribute("usuarioLogeado");
        if (user == null)
            return "redirect:/login";

        Donacion actual = donacionService.obtenerPorId(idDonacion);
        // Solo se puede editar si está en estado PENDIENTE (null, vacío o literal 'PENDIENTE')
        String estadoActual = actual == null ? null : actual.getEstado();
        boolean esPendiente = estadoActual == null
                || estadoActual.trim().isEmpty()
                || "PENDIENTE".equalsIgnoreCase(estadoActual.trim());
        if (!esPendiente) {
            session.setAttribute("donacionError", "Solo se pueden editar donaciones en estado PENDIENTE.");
            return "redirect:/donaciones";
        }

        Donacion d = new Donacion();
        d.setIdDonacion(idDonacion);
        d.setIdUsuarioRegistro(user.getIdUsuario());

        boolean especiePendiente = actual.getIdTipoDonacion() == 2 && "PENDIENTE".equalsIgnoreCase(actual.getEstado());
        if ((actual.getIdTipoDonacion() == 1 || especiePendiente) && cantidad != null && cantidad > 0) {
            d.setCantidad(cantidad);
        } else {
            d.setCantidad(actual.getCantidad());
        }

        d.setDescripcion(trim(descripcion));
        d.setSubtipoDonacion(trim(subtipoDonacion));
        d.setIdActividad(actividad != null && actividad > 0 ? actividad : actual.getIdActividad());

        boolean anonima = "1".equals(donacionAnonima);
        d.setDonacionAnonima(anonima);
        if (!anonima) {
            d.setTipoDonante(trim(tipoDonante));
            d.setDniDonante(trim(dniDonante));
            d.setNombreDonante(trim(nombreDonante));
            d.setCorreoDonante(trim(correoDonante));
            d.setTelefonoDonante(trim(telefonoDonante));
            d.setRucDonante(trim(rucDonante));

            String tipoVal = d.getTipoDonante() != null ? d.getTipoDonante().toUpperCase() : "PERSONA";
            if ("PERSONA".equals(tipoVal)) {
                if (isBlank(d.getDniDonante())) {
                    session.setAttribute("donacionError", "Para persona: ingresa el DNI del donante.");
                    return "redirect:/donaciones";
                }
                if (isBlank(d.getNombreDonante())) {
                    session.setAttribute("donacionError", "Debe ingresar el nombre del donante (persona).");
                    return "redirect:/donaciones";
                }
            } else if ("EMPRESA".equals(tipoVal) || "GRUPO".equals(tipoVal)) {
                if (isBlank(d.getRucDonante())) {
                    session.setAttribute("donacionError", "Para empresa/grupo es obligatorio el RUC.");
                    return "redirect:/donaciones";
                }
            }
        }
        d.setMotivoAnulacion(trim(motivoEdicion));

        try {
            boolean ok = donacionService.actualizarConTesoreria(d, actual);
            if (!ok) {
                session.setAttribute("donacionError", "No se pudo editar la donacion. Verifica el estado y los datos.");
            }
        } catch (Exception e) {
            java.util.logging.Logger.getLogger(getClass().getName()).log(java.util.logging.Level.SEVERE,
                    "Error inesperado al editar donacion", e);
            session.setAttribute("donacionError", "Error inesperado al editar la donacion. Intente nuevamente.");
        }
        return "redirect:/donaciones";
    }

    /* ------------------------------------------------- */
    @PostMapping(params = "accion=cambiar_estado")
    @ResponseBody
    public Map<String, Object> cambiarEstado(@RequestParam int idDonacion,
            @RequestParam String estado,
            HttpSession session) {
        Usuario user = (Usuario) session.getAttribute("usuarioLogeado");
        if (user == null)
            return Map.of("ok", false, "message", "No autorizado");
        try {
            // 1. Obtener datos ANTES del cambio (transaccion propia)
            Donacion antes = donacionService.obtenerPorId(idDonacion);

            // 2. Cambiar estado en la BD (transaccion propia, se commitea independientemente)
            boolean ok = donacionService.cambiarEstado(idDonacion, estado);

            // 3. Integración Tesorería/Inventario (transacción separada)
            //    Si falla, el cambio de estado ya está comiteado.
            if (ok) {
                try {
                    donacionService.ejecutarIntegracionPostCambio(antes, idDonacion, estado, user.getIdUsuario());
                } catch (Exception intEx) {
                    java.util.logging.Logger.getLogger(getClass().getName()).log(java.util.logging.Level.WARNING,
                            "Integración falló pero el estado de la donación #" + idDonacion + " ya fue actualizado",
                            intEx);
                }
            }
            return Map.of("ok", ok, "message", ok ? "Estado actualizado" : "No se pudo actualizar el estado");
        } catch (Exception e) {
            java.util.logging.Logger.getLogger(getClass().getName()).log(java.util.logging.Level.WARNING,
                    "Excepción al cambiar estado de donación #" + idDonacion, e);
            // Verificar si el SP actualizó el estado a pesar de la excepción
            try {
                Donacion actual = donacionService.obtenerPorId(idDonacion);
                if (actual != null && estado.equalsIgnoreCase(actual.getEstado())) {
                    return Map.of("ok", true, "message", "Estado actualizado");
                }
            } catch (Exception ignored) {
            }
            return Map.of("ok", false, "message", "No se pudo actualizar el estado");
        }
    }

    private String trim(String value) {
        return value == null ? null : value.trim();
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}

