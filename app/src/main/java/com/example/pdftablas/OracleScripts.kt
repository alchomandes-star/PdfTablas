package com.example.pdftablas

/** Scripts JavaScript que el WebView ejecuta sobre la página de Oracle WMS. */
internal object OracleScripts {
    // Oracle (Dojo) reacciona a la secuencia completa de puntero y ratón, no solo a click().
    private const val PRESS_JS = """
          const press = element => {
            const r = element.getBoundingClientRect();
            const o = { bubbles: true, cancelable: true, view: window, button: 0,
              pointerId: 1, pointerType: 'mouse', isPrimary: true,
              clientX: r.left + r.width / 2, clientY: r.top + r.height / 2 };
            if (element.focus) element.focus();
            element.dispatchEvent(new PointerEvent('pointerdown', o));
            element.dispatchEvent(new MouseEvent('mousedown', o));
            element.dispatchEvent(new PointerEvent('pointerup', o));
            element.dispatchEvent(new MouseEvent('mouseup', o));
            element.dispatchEvent(new MouseEvent('click', o));
          };
    """

    val DEBUG_DUMP_SCRIPT = """
        (() => {
          const clean = value => (value || '').replace(/\s+/g, ' ').trim();
          const visible = element => !!(element && element.getClientRects().length);
          return Array.from(document.querySelectorAll(
            'a,button,[role="button"],[role="tab"],label,th,[role="columnheader"]'
          )).filter(visible)
            .map(element => clean(element.innerText || element.textContent || element.value))
            .filter(text => text && text.length < 40)
            .slice(0, 80).join(' | ');
        })()
    """.trimIndent()

    val OPEN_MENU_SCRIPT = """
        (() => {
          const clean = value => (value || '').replace(/\s+/g, ' ').trim().toLowerCase();
          const visible = element => !!(element && element.getClientRects().length);
          const treeItem = Array.from(document.querySelectorAll('.dijitTreeLabel[role="treeitem"]'))
            .some(element => visible(element) && clean(element.textContent) === 'cartones');
          if (treeItem) return true;
          const mainMenu = document.getElementById('lgf_main_menu');
          if (!visible(mainMenu)) return false;
          // Un segundo clic volvería a cerrar el menú: solo se repite tras 15 s.
          if (Date.now() - (window.__wmsMenuPressedAt || 0) > 15000) {
            window.__wmsMenuPressedAt = Date.now();
            $PRESS_JS
            press(mainMenu);
          }
          return false;
        })()
    """.trimIndent()

    val CLICK_CARTONES_SCRIPT = """
        (() => {
          const clean = value => (value || '').replace(/\s+/g, ' ').trim().toLowerCase();
          const visible = element => !!(element && element.getClientRects().length);
          const treeItem = Array.from(document.querySelectorAll('.dijitTreeLabel[role="treeitem"]'))
            .find(element => visible(element) && clean(element.textContent) === 'cartones');
          if (!treeItem) return false;
          $PRESS_JS
          press(treeItem);
          return true;
        })()
    """.trimIndent()

    // Pestaña «Cartones» de Oracle. Se busca por su texto: el número del id cambia
    // según el orden en que se abren las pestañas.
    private const val CARTONES_TAB_JS = """
          const clean = value => (value || '').replace(/\s+/g, ' ').trim().toLowerCase();
          // Oracle oculta lo que no se ve con visibility:hidden en un contenedor,
          // así que no basta con que el elemento tenga tamaño.
          const hiddenByAncestor = element => {
            for (let node = element; node; node = node.parentElement) {
              const style = getComputedStyle(node);
              if (style.display === 'none' || style.visibility === 'hidden') return true;
            }
            return false;
          };
          const visible = element => !!(element && element.getClientRects().length) &&
            !hiddenByAncestor(element);
          const homeScreen = document.getElementById('home_container');
          const homeShown = visible(homeScreen);
          const tabs = Array.from(document.querySelectorAll(
            '[id^="tab_container_tablist_view_LGFTab_"][role="tab"]'
          ));
          const cartonesTab = tabs.find(tab => clean(tab.textContent) === 'cartones');
          const isActive = tab => tab.getAttribute('aria-selected') === 'true' ||
            !!tab.closest('.dijitTabChecked');
    """

    // true solo si la pestaña Cartones está activa y su tabla ya se ve.
    val CARTONES_PAGE_SCRIPT = """
        (() => {
          $CARTONES_TAB_JS
          if (homeShown) return false;
          if (tabs.length && !(cartonesTab && isActive(cartonesTab))) return false;
          return Array.from(document.querySelectorAll('[name="ObContainerView.grid"]'))
            .some(visible);
        })()
    """.trimIndent()

    // Si Cartones ya está abierta, la muestra sin pasar por el menú. Desde la pantalla
    // de inicio (iconos o perfil) cambia la página de app_container por API; si no se
    // puede, pulsa su icono, porque pulsar la pestaña no cierra esa pantalla.
    val ACTIVATE_CARTONES_TAB_SCRIPT = """
        (() => {
          $CARTONES_TAB_JS
          $PRESS_JS
          if (homeShown) {
            // Vía principal: la pantalla de inicio y las pestañas son dos páginas de
            // app_container; se elige el contenedor de pestañas y luego Cartones.
            try {
              const framework = window.dijit;
              const app = framework && framework.byId('app_container');
              const page = cartonesTab && framework && framework.getEnclosingWidget(cartonesTab).page;
              const tabContainer = page && page.getParent();
              if (app && tabContainer) {
                app.selectChild(tabContainer);
                tabContainer.selectChild(page);
                return 'clicked';
              }
            } catch (error) {}
            const tile = Array.from(document.querySelectorAll('.lgfSpringBoardFavoriteItem'))
              .find(element => visible(element) && clean(element.textContent) === 'cartones');
            if (!tile) return 'missing';
            press(tile);
            return 'clicked';
          }
          if (!cartonesTab) return 'missing';
          if (isActive(cartonesTab)) return 'active';
          press(cartonesTab);
          return 'clicked';
        })()
    """.trimIndent()

    // Controles de los filtros de Cartones, por nombre y nunca dentro de otra pestaña.
    private const val CARTONES_NAMED_JS = """
          const inCartones = element => {
            const view = element.closest('[name$="View.tab"]');
            return !view || view.getAttribute('name') === 'ObContainerView.tab';
          };
          const named = name => Array.from(document.querySelectorAll('[name="' + name + '"]'))
            .find(element => element.getClientRects().length && inCartones(element));
          const activate = element => {
            const widget = element.closest('.dijitButton') || element;
            (widget.querySelector('input[type="button"]') || widget).click();
          };
    """

    val FILTER_PANEL_READY_SCRIPT = """
        (() => {
          $CARTONES_NAMED_JS
          return !!named('ObContainerView.search_pane.search');
        })()
    """.trimIndent()

    val CLEAR_FILTERS_SCRIPT = """
        (() => {
          $CARTONES_NAMED_JS
          const clear = named('ObContainerView.search_pane.clear');
          if (!clear) return false;
          activate(clear);
          return 'ok';
        })()
    """.trimIndent()

    val OPEN_FILTERS_SCRIPT = """
        (() => {
          $CARTONES_NAMED_JS
          const lens = named('ObContainerView.common_grid_search_action');
          if (!lens) return false;
          activate(lens);
          return true;
        })()
    """.trimIndent()

    val FILL_LPN_SCRIPT_TEMPLATE = """
        (() => {
          const requested = __LPN_VALUE__;
          $CARTONES_NAMED_JS
          const box = named('to_inventory_id__container_id__container_nbr');
          const field = box && box.querySelector('input:not([type="hidden"]),textarea');
          if (!field) return 'No encontré el filtro «Nro LPN».';
          const query = requested.replace(/,+\s*$/, '') + ',';
          const prototype = field instanceof HTMLTextAreaElement
            ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
          const setter = Object.getOwnPropertyDescriptor(prototype, 'value')?.set;
          if (setter) setter.call(field, query); else field.value = query;
          field.dispatchEvent(new Event('input', { bubbles: true }));
          field.dispatchEvent(new Event('keyup', { bubbles: true }));
          field.dispatchEvent(new Event('change', { bubbles: true }));
          field.blur();
          if (field.value.trim() !== query.trim()) {
            return 'No pude escribir el LPN en el filtro «Nro LPN».';
          }
          return 'ok';
        })()
    """.trimIndent()

    val CLICK_SEARCH_SCRIPT = """
        (() => {
          $CARTONES_NAMED_JS
          const search = named('ObContainerView.search_pane.search');
          if (!search) return 'No encontré el botón «Buscar».';
          const widget = search.closest('.dijitButton') || search;
          if (widget.classList.contains('dijitButtonDisabled') ||
              widget.classList.contains('dijitDisabled')) {
            return 'El botón «Buscar» está deshabilitado.';
          }
          activate(search);
          return 'ok';
        })()
    """.trimIndent()

    // Lee las filas de los datos de la tabla Cartones, no del texto en pantalla.
    val FIND_ROWS_SCRIPT_TEMPLATE = """
        (() => {
          const requested = __LPN_VALUE__;
          const clean = value => String(value == null ? '' : value)
            .trim().toLowerCase().replace(/,+\s*$/, '');
          const grid = Array.from(document.querySelectorAll('.lgfGridView'))
            .find(element =>
              element.getAttribute('name') === 'ObContainerView.view.ObContainerView' &&
              element.getClientRects().length
            );
          const view = grid && window.dijit && dijit.byId(grid.id);
          if (!view || typeof view.getAllRows !== 'function') return -1;
          const rows = view.getAllRows();
          if (!Array.isArray(rows)) return -1;
          const lpns = rows.map(row => clean(row.to_inventory_id__container_id__container_nbr));
          // Si quedan filas de otros LPN, el filtro todavía no se aplicó.
          if (lpns.some(lpn => lpn && lpn !== clean(requested))) return 0;
          return lpns.filter(lpn => lpn === clean(requested)).length;
        })()
    """.trimIndent()

    // Cuenta las peticiones de Oracle en curso para saber cuándo terminó de cargar.
    private const val NETWORK_MONITOR_JS = """
          if (!window.__wmsNet) {
            const net = window.__wmsNet = { pending: new Set(), changedAt: Date.now() };
            const begin = () => {
              const request = { at: Date.now() };
              net.pending.add(request);
              net.changedAt = Date.now();
              return () => { net.pending.delete(request); net.changedAt = Date.now(); };
            };
            const send = XMLHttpRequest.prototype.send;
            XMLHttpRequest.prototype.send = function(...args) {
              const end = begin();
              this.addEventListener('loadend', end, { once: true });
              try { return send.apply(this, args); } catch (error) { end(); throw error; }
            };
            const originalFetch = window.fetch;
            if (originalFetch) {
              window.fetch = function(...args) {
                const end = begin();
                return originalFetch.apply(this, args).finally(end);
              };
            }
          }
    """

    // true cuando no quedan peticiones en curso (las de más de 10 s se ignoran).
    val ORACLE_IDLE_SCRIPT = """
        (() => {
          $NETWORK_MONITOR_JS
          const net = window.__wmsNet;
          const busy = Array.from(net.pending).some(request => Date.now() - request.at < 10000);
          return !busy && Date.now() - net.changedAt >= 300;
        })()
    """.trimIndent()

    // Recuerda el idioma y el grupo que la propia página de Oracle manda en sus peticiones,
    // para repetirlos al pedir servicios directamente.
    val CAPTURE_SESSION_CONTEXT_SCRIPT = """
        (() => {
          if (window.__wmsSessionHook) return 'ya-instalado';
          window.__wmsSessionHook = true;
          const open = XMLHttpRequest.prototype.open;
          const send = XMLHttpRequest.prototype.send;
          XMLHttpRequest.prototype.open = function(method, url) {
            this.__wmsUrl = url;
            return open.apply(this, arguments);
          };
          XMLHttpRequest.prototype.send = function(body) {
            try {
              if (typeof body === 'string' && /service_gateway/.test(this.__wmsUrl || '')) {
                const params = new URLSearchParams(body);
                const lang = params.get('curr_lang');
                const group = params.get('curr_group');
                if (lang && group) window.__wmsSession = { lang, group };
              }
            } catch (_) {}
            return send.apply(this, arguments);
          };
          return 'instalado';
        })()
    """.trimIndent()

    // Parte común de los scripts que piden servicios a Oracle directamente (sin usar la
    // pantalla Cartones). Debe ir dentro de una función que ya definió `requested` (el LPN).
    // Devuelve 'waiting-session' hasta que la página de Oracle esté lista; define `call`
    // (petición a un servicio) y `findRows` (busca el LPN de lo reciente a lo antiguo).
    private val ORACLE_SERVICE_JS = """
          const LGF = window.${'$'}LGF;
          const ctx = LGF && LGF.userLoginContext;
          const tokenField = document.querySelector('input[name="csrfmiddlewaretoken"]');
          if (!ctx || !ctx.currFacility || !ctx.currCompany || !tokenField || !tokenField.value) {
            return 'waiting-session';
          }
          const LPN_FIELD = 'to_inventory_id__container_id__container_nbr';
          const CONTAINER_FIELD = 'to_inventory_id__container_id';
          const RANGES = [7, 60, 730];
          const SMALL_PAGE = 200;
          const BIG_PAGE = 5000;
          const TIMEOUT_MS = 40000;
          const clean = value => String(value == null ? '' : value)
            .replace(/\s+/g, ' ').trim().toLowerCase().replace(/,+\s*$/, '');
          const two = n => String(n).padStart(2, '0');
          const dateAgo = days => {
            const d = new Date(Date.now() - days * 24 * 3600 * 1000);
            return d.getFullYear() + '-' + two(d.getMonth() + 1) + '-' + two(d.getDate()) + 'T00:00:00';
          };

          const fac = ctx.currFacility;
          const comp = ctx.currCompany;
          const currFac = JSON.stringify({ id: fac.id, code: fac.code, facility_type_id: fac.facility_type_id });
          const currComp = JSON.stringify({ id: comp.id, code: comp.code });
          const seen = window.__wmsSession || {};
          const lang = seen.lang ||
            (typeof LGF.lang === 'string' && /^[a-z]{2}_[A-Z]{2}${'$'}/.test(LGF.lang) ? LGF.lang : 'es_CL');
          let group = seen.group || '1.SORTER_SOPORTE';
          Object.keys(ctx).forEach(key => {
            if (!seen.group && /^curr.*group/i.test(key) && typeof ctx[key] === 'string') group = ctx[key];
          });
          const token = tokenField.value;

          const call = (service, parmMap, args, fields, pageSize, moduleName, screenName, serviceKwargs) => new Promise((resolve, reject) => {
            const params = new URLSearchParams();
            params.append('service_name', 'cw_service.' + service);
            params.append('curr_fac', currFac);
            params.append('curr_comp', currComp);
            params.append('curr_lang', lang);
            params.append('curr_group', group);
            params.append('parm_map', JSON.stringify(parmMap || {}));
            (fields || []).forEach(field => params.append('fields_to_include', field));
            params.append('records_per_page', String(pageSize || SMALL_PAGE));
            params.append('requested_page_num', '1');
            params.append('service_args', JSON.stringify(args || []));
            params.append('service_kwargs', JSON.stringify(serviceKwargs || {}));
            params.append('fieldstoIncludeLiteralsMap', '{}');
            params.append('module_name', moduleName || 'ObContainerView');
            params.append('screen_name', screenName || 'Cartones');
            params.append('expose_request', 'false');
            const xhr = new XMLHttpRequest();
            xhr.open('POST', LGF.BASE_URL + 'service_gateway/?request.preventCache=' + Date.now(), true);
            xhr.timeout = TIMEOUT_MS;
            xhr.setRequestHeader('X-CSRFToken', token);
            xhr.setRequestHeader('Content-Type', 'application/x-www-form-urlencoded');
            xhr.setRequestHeader('X-Requested-With', 'XMLHttpRequest');
            xhr.onload = () => {
              if (xhr.status !== 200) return reject(new Error('Oracle respondió HTTP ' + xhr.status + '.'));
              try { resolve(JSON.parse(xhr.responseText)); }
              catch (_) { reject(new Error('Oracle devolvió una respuesta no válida.')); }
            };
            xhr.ontimeout = () => reject(new Error('Oracle no respondió a tiempo.'));
            xhr.onerror = () => reject(new Error('Error de red con Oracle.'));
            xhr.send(params.toString());
          });

          const searchIn = (days, pageSize, fields) => {
            const parm = {};
            parm[LPN_FIELD] = requested;
            parm.from_to_inventory_id__container_id__create_ts = dateAgo(days);
            parm.from_to_inventory_id__container_id__status_id = 60;
            parm.to_to_inventory_id__container_id__status_id = 91;
            return call('search_ob_containers', parm, [], fields, pageSize);
          };

          // Filas del LPN (todas las asignaciones del cartón). Lanza Error con un mensaje legible.
          const findRows = async extraFields => {
            const fields = [LPN_FIELD, CONTAINER_FIELD].concat(extraFields || []);
            let rows = [];
            for (let i = 0; i < RANGES.length && !rows.length; i++) {
              let page = SMALL_PAGE;
              let result = await searchIn(RANGES[i], page, fields);
              if (!result || !result.success || !Array.isArray(result.result_set)) {
                throw new Error('Oracle no pudo buscar el LPN.');
              }
              if (result.result_set.length >= page) {
                page = BIG_PAGE;
                result = await searchIn(RANGES[i], page, fields);
                if (!result || !result.success || !Array.isArray(result.result_set)) {
                  throw new Error('Oracle no pudo buscar el LPN.');
                }
                if (result.result_set.length >= page) throw new Error('El LPN tiene demasiadas filas.');
              }
              const match = result.result_set.filter(row => clean(row[LPN_FIELD]) === clean(requested));
              if (match.length && match.length !== result.result_set.length) {
                throw new Error('La búsqueda trajo filas de otro LPN.');
              }
              rows = match;
            }
            if (!rows.length) throw new Error('Oracle no encontró ese LPN.');
            const containers = new Set(rows.map(row => String(row[CONTAINER_FIELD])));
            if (containers.size !== 1 || containers.has('undefined')) {
              throw new Error('El LPN devuelve varios cartones o datos incompletos.');
            }
            return rows;
          };
    """.trimIndent()

    // Genera la Lista Empaque pidiéndola directamente a los servicios de Oracle, sin usar la
    // pantalla Cartones: busca el LPN, comprueba que no pida formulario de impresión y genera
    // el PDF con todas las asignaciones del cartón.
    // Responde 'waiting…' mientras trabaja, 'pdf:<url completa>' al terminar o 'error: …'.
    val DIRECT_PACKING_LIST_SCRIPT_TEMPLATE = """
        (() => {
          const requested = __LPN_VALUE__;
          const flow = __FLOW_ID__;
          const existing = window.__wmsDirect;
          if (existing && existing.flow === flow) return existing.status;
          $ORACLE_SERVICE_JS
          const job = window.__wmsDirect = { flow, status: 'waiting-search' };
          const fail = message => { job.status = 'error: ' + message; };

          (async () => {
            try {
              // La comprobación de impresión se pide mientras se busca.
              const configPromise = call('is_container_prompt_print_enabled', {}, [], [], 25);
              configPromise.catch(() => {});

              const rows = await findRows([]);
              const ids = rows.map(row => Number(row.id));
              if (new Set(ids).size !== ids.length || ids.some(id => !Number.isFinite(id))) {
                return fail('Las asignaciones del LPN no son válidas.');
              }

              job.status = 'waiting-generate';
              const config = await configPromise;
              if (!config || !config.success) return fail('No pude comprobar la impresión en Oracle.');
              if (config.data) return fail('Oracle pide un formulario de impresión para este cartón.');

              const response = await call('generate_packing_list', {}, [ids], [], 25);
              if (!response || !response.success) return fail('Oracle no generó la Lista Empaque.');
              let name = (response.result_set && response.result_set.length) ? response.result_set[0] : null;
              if (!name) name = response.message;
              const found = name && String(name).match(/[A-Za-z0-9_.-]+\.pdf/i);
              if (!found) return fail('Oracle no devolvió el nombre del PDF.');
              job.status = 'pdf:' + new URL(LGF.BASE_URL + 'get_pdf/' + found[0], window.location.href).href;
            } catch (error) {
              fail(error && error.message ? error.message : 'falló la consulta.');
            }
          })();
          return job.status;
        })()
    """.trimIndent()

    // Datos del LPN para mostrar en la app: Nro Pallet, Destino, Ubic Actual y Caída (la
    // ubicación actual del LPN en la pantalla MHE Cartones).
    // Responde 'waiting…' mientras trabaja, 'info:{json}' al terminar o 'error: …'.
    val LPN_INFO_SCRIPT_TEMPLATE = """
        (() => {
          const requested = __LPN_VALUE__;
          const flow = __FLOW_ID__;
          const jobs = window.__wmsInfoJobs = window.__wmsInfoJobs || {};
          const existing = jobs[flow];
          if (existing) return existing.status;
          Object.keys(jobs).forEach(key => {
            if (Number(key) < flow - 30) delete jobs[key];
          });
          $ORACLE_SERVICE_JS
          const job = jobs[flow] = { flow, status: 'waiting-search' };
          const fail = message => { job.status = 'error: ' + message; };
          const PALLET = 'to_inventory_id__container_id__pallet_id__pallet_nbr';
          const DESTINATION = 'order_dtl_id__order_id__dest_facility_id__code';
          const DESTINATION_NAME = 'order_dtl_id__order_id__dest_facility_id__name';
          const CURRENT_LOCATION = 'calc_to_location';
          // Valores distintos y no vacíos de un campo, separados por coma.
          const values = (rows, field) => Array.from(new Set(
            rows.map(row => String(row[field] == null ? '' : row[field]).trim()).filter(Boolean)
          )).join(', ');

          // «NOMBRE (código)»; si hay varios destinos distintos, se listan todos.
          const destinations = rows => Array.from(new Set(rows.map(row => {
            const code = String(row[DESTINATION] == null ? '' : row[DESTINATION]).trim();
            const name = String(row[DESTINATION_NAME] == null ? '' : row[DESTINATION_NAME]).trim();
            return name && code ? name + ' (' + code + ')' : (name || code);
          }).filter(Boolean))).join(', ');

          // Caída: current_location del registro más reciente del LPN en MHE Cartones.
          const readDrop = async () => {
            const parm = { ob_lpn_nbr: requested };
            const response = await call(
              'search_from_mhe_ob_lpn_hdrs', parm, [],
              ['ob_lpn_nbr', 'current_location', 'packed_ts', 'id'], SMALL_PAGE,
              'FromMheObLpnHdrView', 'MHE Cartones', { return_values_map: true }
            );
            if (!response || !response.success || !Array.isArray(response.result_set)) {
              throw new Error('MHE Cartones no respondió.');
            }
            const mine = response.result_set.filter(row => clean(row.ob_lpn_nbr) === clean(requested));
            const stamp = row => {
              const value = row.packed_ts && typeof row.packed_ts === 'object' ? row.packed_ts._value : row.packed_ts;
              return String(value || '');
            };
            mine.sort((a, b) => stamp(b).localeCompare(stamp(a)) || Number(b.id) - Number(a.id));
            const raw = mine.length ? mine[0].current_location : '';
            const location = raw && typeof raw === 'object' && Object.prototype.hasOwnProperty.call(raw, '_value')
            ? raw._value
            : raw;
            return String(location == null ? '' : location).trim();
          };

          (async () => {
  const data = {
    lpn: requested,
    pallet: '',
    destination: '',
    currentLocation: '',
    drop: '',
    dropError: '',
    mainLoading: true,
    dropLoading: true,
    mainError: ''
  };

  const publish = () => {
    job.status = 'partial:' + JSON.stringify(data);
  };

  publish();

  // MHE es lento y a ratos falla: se reintenta la Caída (hasta 3 intentos) antes de rendirse.
  const readDropWithRetry = async () => {
    let lastError;
    for (let attempt = 1; attempt <= 3; attempt++) {
      try {
        return await readDrop();
      } catch (error) {
        lastError = error;
        if (attempt < 3) await new Promise(resolve => setTimeout(resolve, 1500));
      }
    }
    throw lastError;
  };

  const dropPromise = readDropWithRetry().then(
    value => {
      data.drop = value;
      data.dropLoading = false;
      publish();
    },
    error => {
      data.dropError = error && error.message ? error.message : 'falló';
      data.dropLoading = false;
      publish();
    }
  );

  const mainPromise = findRows([
    PALLET, DESTINATION, DESTINATION_NAME, CURRENT_LOCATION
  ]).then(rows => {
    data.pallet = values(rows, PALLET);
    data.destination = destinations(rows);
    data.currentLocation = values(rows, CURRENT_LOCATION);
    data.mainLoading = false;
    publish();
  }).catch(error => {
    data.mainError = error && error.message
      ? error.message
      : 'falló la consulta';
    data.mainLoading = false;
    publish();
  });

  await Promise.all([dropPromise, mainPromise]);

  job.status = 'info:' + JSON.stringify(data);
})();
return job.status;
        })()
    """.trimIndent()

    val PREPARE_CSV_EXPORT_SCRIPT = """
        (() => {
          const visible = e => !!(e && e.getClientRects().length &&
            getComputedStyle(e).visibility === 'visible');
          const grid = Array.from(document.querySelectorAll('.lgfGridView'))
            .find(e => e.getAttribute('name') === 'ObContainerView.view.ObContainerView' &&
              visible(e));
          if (!grid) return 'waiting-grid';
          const oldLink = Array.from(grid.querySelectorAll('a[href]')).find(e =>
            visible(e) && /\/get_csv\//i.test(new URL(e.href, location.href).pathname)
          );
          window.__oraclePreviousCsvHref = oldLink ? oldLink.href : '';
          window.__wmsExport = {};
          return 'ok';
        })()
    """.trimIndent()

    val OPEN_CSV_EXPORT_MENU_SCRIPT = """
        (() => {
          const visible = e => !!(e && e.getClientRects().length &&
            getComputedStyle(e).visibility === 'visible');
          const menu = Array.from(document.querySelectorAll('[name]'))
            .find(e => e.getAttribute('name') === 'ObContainerView.common_grid_export_csv_action' &&
              visible(e));
          if (menu) return 'open';
          const grid = Array.from(document.querySelectorAll('.lgfGridView'))
            .find(e => e.getAttribute('name') === 'ObContainerView.view.ObContainerView' &&
              visible(e));
          if (!grid) return 'waiting-grid';
          const wrapper = Array.from(grid.querySelectorAll('[name]'))
            .find(e => e.getAttribute('name') === 'ObContainerView.common_grid_export_action');
          const button = wrapper && wrapper.querySelector('[role="button"]');
          if (!visible(button) || button.getAttribute('aria-disabled') === 'true') {
            return 'waiting-export';
          }
          const state = window.__wmsExport || (window.__wmsExport = {});
          const widget = window.dijit && dijit.getEnclosingWidget(wrapper);
          if (!widget || !widget.openDropDown) return 'waiting-export';
          if (state.menuAt && Date.now() - state.menuAt < 2000) return 'waiting-menu';
          state.menuAt = Date.now();
          widget.focus();
          widget.openDropDown();
          return 'waiting-menu';
        })()
    """.trimIndent()

    val CLICK_EXPORT_CSV_SCRIPT = """
        (() => {
          const state = window.__wmsExport || (window.__wmsExport = {});
          const confirming = Array.from(document.querySelectorAll('[role="dialog"]'))
            .some(e => e.getClientRects().length && getComputedStyle(e).visibility === 'visible' &&
              /documento.*preparad/i.test(e.innerText || ''));
          if (confirming) return 'done';
          const wrapper = Array.from(document.querySelectorAll('[name]'))
            .find(e => e.getAttribute('name') === 'ObContainerView.common_grid_export_csv_action' &&
              e.getClientRects().length && getComputedStyle(e).visibility === 'visible');
          const button = wrapper && wrapper.querySelector('[role="button"]');
          if (!button || !button.getClientRects().length ||
              button.getAttribute('aria-disabled') === 'true') return 'waiting';
          const input = wrapper.querySelector('input[type="button"]');
          if (!state.csvAt && input) {
            state.csvAt = Date.now();
            input.click();
            return 'clicked';
          }
          // Se pulsa una sola vez para no pedir dos veces la exportación.
          return 'waiting';
        })()
    """.trimIndent()

    val ACCEPT_CSV_EXPORT_SCRIPT = """
        (() => {
          const dialog = Array.from(document.querySelectorAll('[role="dialog"]'))
            .find(e => e.getClientRects().length && getComputedStyle(e).visibility === 'visible' &&
              /documento.*preparad/i.test(e.innerText || ''));
          if (!dialog) return 'not-visible';
          const wrapper = Array.from(dialog.querySelectorAll('[name]'))
            .find(e => e.getAttribute('name') === 'dialog.alert.ok');
          const button = wrapper && wrapper.querySelector('[role="button"]');
          if (!button || !button.getClientRects().length ||
              button.getAttribute('aria-disabled') === 'true') return 'waiting-button';
          const state = window.__wmsExport || (window.__wmsExport = {});
          const input = wrapper.querySelector('input[type="button"]');
          if (!input) return 'waiting-button';
          if (!state.okAt) {
            state.okAt = Date.now();
            input.click();
            return 'clicked';
          }
          if (state.okAt && Date.now() - state.okAt < 2000) return 'waiting-close';
          // La ventana sigue abierta: se vuelve a pulsar Aceptar.
          state.okAt = Date.now();
          if (input) input.click();
          return 'clicked';
        })()
    """.trimIndent()

    val FIND_NEW_CSV_DOWNLOAD_SCRIPT = """
        (() => {
          const grid = Array.from(document.querySelectorAll('.lgfGridView'))
            .find(e => e.getAttribute('name') === 'ObContainerView.view.ObContainerView' &&
              e.getClientRects().length && getComputedStyle(e).visibility === 'visible');
          if (!grid || typeof window.__oraclePreviousCsvHref !== 'string') return 'waiting';
          const link = Array.from(grid.querySelectorAll('a[href]')).find(e => {
            const url = new URL(e.href, location.href);
            return e.getClientRects().length && getComputedStyle(e).visibility === 'visible' &&
              (e.innerText || '').trim().toLowerCase() === 'descargar' &&
              url.origin === location.origin && /\/get_csv\//i.test(url.pathname) &&
              url.href !== window.__oraclePreviousCsvHref;
          });
          return link ? link.href : 'waiting';
        })()
    """.trimIndent()

    val CLICK_CSV_DOWNLOAD_SCRIPT_TEMPLATE = """
        (() => {
          const target = __CSV_URL__;
          const link = Array.from(document.querySelectorAll('a[href]')).find(e =>
            e.href === target && e.getClientRects().length &&
            getComputedStyle(e).visibility === 'visible'
          );
          if (!link) return 'missing';
          link.click();
          return 'clicked';
        })()
    """.trimIndent()

    val SELECT_FIRST_RESULT_VALUE_SCRIPT_TEMPLATE = """
        (() => {
          const requested = __LPN_VALUE__;
          const flow = __FLOW_ID__;
          const clean = value => String(value == null ? '' : value)
            .replace(/\s+/g, ' ').trim().toLowerCase().replace(/,+\s*$/, '');
          const grid = Array.from(document.querySelectorAll('.lgfGridView'))
            .find(element =>
              element.getAttribute('name') === 'ObContainerView.view.ObContainerView' &&
              element.getClientRects().length &&
              getComputedStyle(element).visibility === 'visible'
            );
          const view = grid && window.dijit && dijit.byId(grid.id);
          if (!view || !view.grid || !view.store ||
              typeof view.getAllRows !== 'function' ||
              typeof view.getSelectedIds !== 'function') return 'waiting-grid';
          const rows = view.getAllRows();
          if (!Array.isArray(rows)) return 'waiting-rows';
          const item = rows.find(row =>
            clean(row.to_inventory_id__container_id__container_nbr) === clean(requested)
          );
          if (!item) return 'matching-row-not-found';
          const row = view.grid.row(item.id);
          if (!row || !row.element) return 'matching-row-not-rendered';
          let state = window.__oraclePdfCellSelection;
          if (!state || state.flow !== flow) {
            if (typeof view.grid.clearSelection !== 'function') return 'cannot-clear-selection';
            view.grid.clearSelection();
            state = window.__oraclePdfCellSelection = { flow, commanded: false };
          }
          const selected = view.getSelectedIds();
          if (state.commanded && Array.isArray(selected) &&
              selected.some(id => String(id) === String(item.id))) {
            const wrapper = grid.querySelector('[name="ObContainerView.generate_packing_list"]');
            const button = wrapper && wrapper.querySelector('[role="button"],button');
            const widget = button && button.id && dijit.byId(button.id);
            if (!button || button.getAttribute('aria-disabled') === 'true' ||
                button.disabled || (widget && widget.disabled) ||
                (wrapper && wrapper.classList.contains('dijitDisabled'))) {
              return 'waiting-for-button-enabled';
            }
            if (button.getAttribute('aria-disabled') === 'false' ||
                (widget && widget.disabled === false) || button.disabled === false) {
              return 'selected-and-enabled';
            }
            return 'button-state-unknown';
          }
          // Se marca la fila con el comando probado en la consola; se repite si no quedó marcada.
          if (state.tapAt && Date.now() - state.tapAt < 1500) return 'waiting-for-cell-selection';
          const target = Array.from(row.element.querySelectorAll('td,[role="gridcell"]'))
            .find(cell => clean(cell.innerText || cell.textContent));
          if (!target) return 'waiting-for-visible-cell';
          $PRESS_JS
          target.scrollIntoView({ block: 'center', inline: 'nearest' });
          press(target);
          state.commanded = true;
          state.tapAt = Date.now();
          return 'waiting-for-cell-selection';
        })()
    """.trimIndent()
    val DOWNLOAD_WINDOW_BRIDGE_SCRIPT = """
        (() => {
          if (window.__oraclePdfWindowBridge) return;
          const originalOpen = window.open;
          window.open = function(url) {
            try {
              const target = new URL(String(url || ''), window.location.href);
              if (target.origin === window.location.origin &&
                  /^\/get_pdf(?:\/|$)/i.test(target.pathname)) {
                window.location.href = target.href;
                return window;
              }
            } catch (_) {}
            return originalOpen.apply(this, arguments);
          };
          window.__oraclePdfWindowBridge = true;
        })()
    """.trimIndent()

    val CLICK_PACKING_LIST_SCRIPT = """
        (() => {
          const action = Array.from(document.querySelectorAll(
            '[name="ObContainerView.generate_packing_list"]'
          )).find(element => element.getClientRects().length &&
            getComputedStyle(element).visibility === 'visible');
          const input = action && action.querySelector('input[type="button"]');
          if (!input) return 'waiting';
          if (action.classList.contains('dijitDisabled')) return 'button-disabled';
          input.click();
          return 'clicked';
        })()
    """.trimIndent()

    /** Lanza (sin esperar) la consulta search_items de un grupo de códigos y guarda el resultado en window. */
    val ITEM_COSTS_START_SCRIPT_TEMPLATE = """
        (() => {
          const codes = __CODES__;
          const reqId = __REQ_ID__;
          const PAGE = 200;
          const LGF = window.${'$'}LGF, ctx = LGF && LGF.userLoginContext;
          const tokenField = document.querySelector('input[name="csrfmiddlewaretoken"]');
          if (!ctx || !ctx.currFacility || !tokenField) return 'not-ready';
          const fac = ctx.currFacility, comp = ctx.currCompany;
          const seen = window.__wmsSession || {};
          const unwrap = v => (v && typeof v === 'object' && '_value' in v) ? v._value : v;
          const text = v => { const u = unwrap(v); return u == null ? '' : String(u).trim(); };
          const p = new URLSearchParams();
          p.append('service_name', 'cw_service.search_items');
          p.append('curr_fac', JSON.stringify({ id: fac.id, code: fac.code, facility_type_id: fac.facility_type_id }));
          p.append('curr_comp', JSON.stringify({ id: comp.id, code: comp.code }));
          p.append('curr_lang', seen.lang || 'es_CL');
          p.append('curr_group', seen.group || '1.SORTER_SOPORTE');
          p.append('parm_map', JSON.stringify({ code: codes.join(',') + ',' }));
          ['code', 'item_alternate_code', 'description', 'barcode', 'unit_cost', 'itemmetrics__std_case_qty']
            .forEach(f => p.append('fields_to_include', f));
          p.append('records_per_page', String(PAGE)); p.append('requested_page_num', '1');
          p.append('service_args', '[]'); p.append('service_kwargs', JSON.stringify({ return_values_map: true }));
          p.append('fieldstoIncludeLiteralsMap', '{}');
          p.append('module_name', 'ItemView'); p.append('screen_name', 'Productos'); p.append('expose_request', 'false');
          window.__lpnCosts = window.__lpnCosts || {};
          window.__lpnCosts[reqId] = { state: 'pending' };
          const done = value => { window.__lpnCosts[reqId] = value; };
          const x = new XMLHttpRequest();
          x.open('POST', LGF.BASE_URL + 'service_gateway/?request.preventCache=' + Date.now(), true);
          x.timeout = 60000;
          x.setRequestHeader('X-CSRFToken', tokenField.value);
          x.setRequestHeader('Content-Type', 'application/x-www-form-urlencoded');
          x.setRequestHeader('X-Requested-With', 'XMLHttpRequest');
          x.onload = () => {
            try {
              const r = JSON.parse(x.responseText);
              if (r && r.success === false) {
                done({ state: 'error', message: String(r.message || 'Oracle rechazó la consulta.') });
                return;
              }
              const rows = (r && r.result_set) || [];
              done({
                state: 'ok',
                truncated: rows.length >= PAGE,
                rows: rows.map(row => ({ code: text(row.code), cost: text(row.unit_cost) }))
              });
            } catch (e) {
              done({ state: 'error', message: 'Respuesta de Oracle no válida.' });
            }
          };
          x.ontimeout = () => done({ state: 'error', message: 'Oracle no respondió a tiempo.' });
          x.onerror = () => done({ state: 'error', message: 'Error de red al consultar Oracle.' });
          x.send(p.toString());
          return 'started';
        })()
    """.trimIndent()

    val ITEM_COSTS_POLL_SCRIPT_TEMPLATE = """
        (() => {
          const reqId = __REQ_ID__;
          const value = (window.__lpnCosts || {})[reqId];
          if (!value) {
            return JSON.stringify({
              state: 'error',
              message: 'Oracle perdió la consulta (¿se recargó la página?).'
            });
          }
          if (value.state !== 'pending') delete window.__lpnCosts[reqId];
          return JSON.stringify(value);
        })()
    """.trimIndent()
}
