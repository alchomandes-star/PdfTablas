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
          const clickable =
            'button,a,[role="button"],[onclick],.x-btn,.x-tool,[tabindex]';
          const menuItems = Array.from(document.querySelectorAll(
            '[role="menuitem"],.x-menu-item,.menu-item,[class*="menuitem"]'
          )).filter(element => visible(element) && clean(element.innerText) === 'cartones');
          if (menuItems.length) return true;
          $PRESS_JS
          const treeItem = Array.from(document.querySelectorAll('.dijitTreeLabel[role="treeitem"]'))
            .some(element => visible(element) && clean(element.textContent) === 'cartones');
          if (treeItem) return true;
          const mainMenu = document.getElementById('lgf_main_menu');
          if (visible(mainMenu)) {
            // Se pulsa una sola vez: un segundo clic volvería a cerrar el menú.
            const elapsed = Date.now() - (window.__wmsMenuPressedAt || 0);
            if (elapsed > 15000) {
              window.__wmsMenuPressedAt = Date.now();
              press(mainMenu);
              return false;
            }
            return elapsed > 2500;
          }
          const targetOf = element => element.closest(clickable) || element;
          const triggers = Array.from(document.querySelectorAll(
            clickable + ',[aria-label],[title],[data-qtip],[class*="hamburger"],' +
            '[class*="fa-bars"],[class*="navicon"],[class*="x-tool"],[class*="menu"]'
          )).filter(visible).map(targetOf);
          const unique = Array.from(new Set(triggers));
          const trigger = unique.find(element => {
            const description = [
              element.getAttribute('aria-label'),
              element.getAttribute('title'),
              element.getAttribute('data-qtip'),
              element.getAttribute('class')
            ].join(' ');
            return /menu|navigation|hamburger|navicon|fa-bars|x-tool.*toggle/i
              .test(description);
          });
          if (!trigger) return false;
          trigger.click();
          return true;
        })()
    """.trimIndent()

    val CLICK_CARTONES_SCRIPT = """
        (() => {
          const clean = value => (value || '').replace(/\s+/g, ' ').trim().toLowerCase();
          const visible = element => !!(element && element.getClientRects().length);
          $PRESS_JS
          const treeItem = Array.from(document.querySelectorAll('.dijitTreeLabel[role="treeitem"]'))
            .find(element => visible(element) && clean(element.textContent) === 'cartones');
          if (treeItem) {
            press(treeItem);
            return true;
          }
          const candidates = Array.from(document.querySelectorAll(
            '[role="menuitem"],.x-menu-item,a,button,[role="tab"],[onclick],span,div'
          )).filter(element => visible(element) &&
            clean(element.innerText || element.textContent) === 'cartones');
          if (!candidates.length) return false;
          const menuItem = candidates.find(element =>
            element.closest('[role="menu"],.x-menu,.x-menu-list')
          ) || candidates.find(element =>
            element.closest('[role="menuitem"],.x-menu-item')
          ) || candidates[0];
          const target = menuItem.closest(
            '[role="menuitem"],.x-menu-item,button,a,[role="tab"],[onclick],[tabindex]'
          ) || menuItem;
          target.click();
          return true;
        })()
    """.trimIndent()

    // Pestaña «Cartones» de Oracle. Se busca por su texto: el número del id cambia
    // según el orden en que se abren las pestañas.
    private const val CARTONES_TAB_JS = """
          const clean = value => (value || '').replace(/\s+/g, ' ').trim().toLowerCase();
          const visible = element => !!(element && element.getClientRects().length);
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
          if (tabs.length && !(cartonesTab && isActive(cartonesTab))) return false;
          if (Array.from(document.querySelectorAll('[name="ObContainerView.grid"]'))
            .some(visible)) return true;
          return Array.from(document.querySelectorAll('table,[role="grid"]'))
            .some(grid => {
              if (!visible(grid)) return false;
              const text = clean(grid.innerText || grid.textContent);
              return text.includes('nro lpn') &&
                text.includes('nro pallet') &&
                text.includes('estado lpn') &&
                text.includes('codigo');
            });
        })()
    """.trimIndent()

    // Si Cartones ya está abierta en otra pestaña, la pulsa sin pasar por el menú.
    val ACTIVATE_CARTONES_TAB_SCRIPT = """
        (() => {
          $CARTONES_TAB_JS
          if (!cartonesTab) return 'missing';
          if (isActive(cartonesTab)) return 'active';
          $PRESS_JS
          press(cartonesTab);
          return 'clicked';
        })()
    """.trimIndent()

    // Panel de filtros de Cartones: se ubica por el nombre de su botón Buscar y
    // nunca se usan controles que estén dentro de la vista de otra pestaña.
    private const val CARTONES_PANEL_JS = """
          const shown = element => !!(element && element.getClientRects().length);
          const inCartones = element => {
            const view = element.closest('[name$="View.tab"]');
            return !view || view.getAttribute('name') === 'ObContainerView.tab';
          };
          const searchSelector = '[name="ObContainerView.search_pane.search"]';
          const searchButton = Array.from(document.querySelectorAll(searchSelector)).find(shown);
          const buttonsNamed = (root, label) =>
            Array.from(root.querySelectorAll('.dijitButtonText'))
              .filter(text => shown(text) && text.textContent.trim().toLowerCase() === label)
              .map(text => text.closest('.dijitButton'))
              .filter(Boolean);
          let panel = null;
          for (let parent = searchButton && searchButton.parentElement;
               parent && parent !== document.body; parent = parent.parentElement) {
            if (buttonsNamed(parent, 'borrar').length && Array.from(parent.querySelectorAll(
              'input:not([type="hidden"]):not([type="button"]),textarea'
            )).some(shown)) {
              panel = parent;
              break;
            }
          }
          const visible = element => shown(element) && inCartones(element) &&
            (!panel || panel.contains(element));
          const activate = widget => (widget.querySelector('input[type="button"]') || widget).click();
    """

    val FILTER_PANEL_READY_SCRIPT = """
        (() => {
          const clean = value => (value || '').replace(/\s+/g, ' ').trim().toLowerCase();
          $CARTONES_PANEL_JS
          if (searchButton) return true;
          // El botón existe pero está oculto: el panel de Cartones está cerrado.
          if (document.querySelector(searchSelector)) return false;
          const exactText = (element, expected) =>
            clean(element.innerText || element.textContent || element.value) === expected;
          const hasFieldLabel = Array.from(document.querySelectorAll(
            'label,[class*="label"],td,th,span,div'
          )).some(element => visible(element) && exactText(element, 'nro lpn'));
          const controls = Array.from(document.querySelectorAll(
            'button,input,[role="button"],a,[onclick],span,div'
          )).filter(visible);
          return hasFieldLabel &&
            controls.some(element => exactText(element, 'buscar')) &&
            controls.some(element => exactText(element, 'borrar'));
        })()
    """.trimIndent()

    val CLEAR_FILTERS_SCRIPT = """
        (() => {
          const clean = value => (value || '').replace(/\s+/g, ' ').trim().toLowerCase();
          $CARTONES_PANEL_JS
          const namedClear = Array.from(document.querySelectorAll(
            '[name="ObContainerView.search_pane.clear"]'
          )).find(visible);
          if (namedClear) {
            activate(namedClear.closest('.dijitButton') || namedClear);
            return 'ok';
          }
          if (panel) {
            activate(buttonsNamed(panel, 'borrar')[0]);
            return 'ok';
          }
          const clickables =
            'button,input[type="button"],input[type="submit"],[role="button"],a,[onclick],' +
            '.x-btn,.x-button,[tabindex]';
          const targetOf = element => element.closest(clickables) || element;
          const buttons = Array.from(document.querySelectorAll(
            clickables + ',span,div'
          )).filter(element => visible(element) &&
            clean(element.innerText || element.textContent || element.value) === 'borrar')
            .map(targetOf);
          const unique = Array.from(new Set(buttons)).filter(element =>
            element.getAttribute('aria-disabled') !== 'true' && !element.disabled
          );
          if (!unique.length) return false;
          const button = unique.find(element => {
            for (let parent = element.parentElement;
                 parent && parent !== document.body; parent = parent.parentElement) {
              const text = clean(parent.innerText || parent.textContent);
              if (text.includes('nro lpn') && text.includes('buscar')) return true;
            }
            return false;
          }) || (unique.length === 1 ? unique[0] : null);
          if (!button) return false;
          button.click();
          return 'ok';
        })()
    """.trimIndent()

    val OPEN_FILTERS_SCRIPT = """
        (() => {
          const clean = value => (value || '').replace(/\s+/g, ' ').trim().toLowerCase();
          const visible = element => !!(element && element.getClientRects().length);
          const searchAction = Array.from(document.querySelectorAll(
            '[name="ObContainerView.common_grid_search_action"]'
          )).find(visible);
          const searchInput = searchAction && searchAction.querySelector('input[type="button"]');
          if (searchInput) {
            searchInput.click();
            return true;
          }
          const clickable =
              'button,a,[role="button"],[onclick],.x-btn,.x-tool,[tabindex]';
          const targetOf = element => element.closest(clickable) || element;
          const actions = Array.from(document.querySelectorAll(
            'button,a,[role="button"],[onclick],span,div'
          )).filter(element => visible(element) &&
            clean(element.innerText || element.textContent) === 'imprime etiq salida')
              .map(targetOf);
          const printAction = Array.from(new Set(actions))[0];
          if (!printAction) return false;
          const named = element => {
              const description = [
                element.getAttribute('aria-label'),
                element.getAttribute('title'),
                element.getAttribute('data-qtip'),
                element.getAttribute('alt'),
                element.getAttribute('class')
              ].join(' ');
              return /search|buscar|magnif|filter|filtro/i.test(description);
          };
          for (let parent = printAction.parentElement;
                 parent && parent !== document.body; parent = parent.parentElement) {
              const controls = Array.from(parent.querySelectorAll(
                clickable + ',[class*="search"],[class*="magnif"],[class*="filter"],' +
                '[class*="icon"],i,svg,img,span'
              )).filter(visible).map(targetOf);
              const preceding = Array.from(new Set(controls)).filter(element =>
                element !== printAction &&
                !element.contains(printAction) &&
                (element.compareDocumentPosition(printAction) &
                  Node.DOCUMENT_POSITION_FOLLOWING) !== 0
              );
              const searchControl = preceding.find(named);
              if (searchControl) {
                searchControl.click();
                return true;
              }
              const iconControls = preceding.filter(element =>
                !clean(element.innerText || element.textContent) &&
                /icon|search|magnif|x-btn|x-tool|fa-/i.test(
                  element.getAttribute('class') || ''
                )
              );
              if (iconControls.length >= 2) {
                iconControls[iconControls.length - 1].click();
                return true;
              }
          }
          return false;
        })()
    """.trimIndent()

    val FILL_LPN_SCRIPT_TEMPLATE = """
        (() => {
          const requested = __LPN_VALUE__;
          const clean = value => (value || '').replace(/\s+/g, ' ').trim().toLowerCase();
          $CARTONES_PANEL_JS
          const fields = Array.from(document.querySelectorAll(
            'input:not([type="hidden"]),textarea'
          )).filter(element => {
            if (!visible(element)) return false;
            const type = clean(element.type);
            return !['button', 'submit', 'reset', 'checkbox', 'radio'].includes(type);
          });
          const labelText = element =>
            clean(element.innerText || element.textContent)
              .replace(/[\s:*]+$/, '').trim();
          const labels = Array.from(document.querySelectorAll(
            'label,[class*="label"],td,th,span'
          )).filter(element => visible(element) && labelText(element) === 'nro lpn');
          const labelPriority = element => element.tagName === 'LABEL' ? 0 :
            /label/i.test(element.getAttribute('class') || '') ? 1 :
            element.tagName === 'TH' ? 3 : 2;
          labels.sort((left, right) =>
            labelPriority(left) - labelPriority(right)
          );
          // Primero, el campo «Nro LPN» de Cartones por su nombre.
          let field = fields.find(element => element.closest(
            '[name="to_inventory_id__container_id__container_nbr"]'
          )) || null;
          for (const label of field ? [] : labels) {
            const labelFor = label.getAttribute('for');
            if (labelFor) {
              field = fields.find(element => element.id === labelFor);
              if (field) break;
            }
            for (let parent = label, depth = 0;
                 !field && parent && parent !== document.body && depth < 6;
                 parent = parent.parentElement, depth++) {
              const nearby = Array.from(parent.querySelectorAll(
                'input:not([type="hidden"]),textarea'
              )).filter(element => fields.includes(element));
              if (!nearby.length) continue;
              field = nearby.find(element => {
                const attributes = [
                  element.id, element.name, element.title, element.placeholder,
                  element.getAttribute('aria-label')
                ].map(clean).join(' ');
                return /nro\s*lpn/.test(attributes);
              }) || nearby[0];
            }
            if (field) break;
          }
          if (!field) field = fields.find(element => {
            const attributes = [
              element.id, element.name, element.title, element.placeholder,
              element.getAttribute('aria-label')
            ].map(clean).join(' ');
            return /nro\s*lpn/.test(attributes);
          });
          if (!field) {
            field = fields.find(element => {
              for (let parent = element.parentElement;
                   parent && parent !== document.body; parent = parent.parentElement) {
                if (labelText(parent) === 'nro lpn') {
                  return true;
                }
              }
              return false;
            });
          }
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
          if (clean(field.value) !== clean(query)) {
            return 'No pude escribir el LPN en el filtro «Nro LPN».';
          }
          window.__oracleWmsLpnField = field;
          window.__oracleWmsLpnFieldId = field.id || '';
          window.__oracleWmsLpnFieldName = field.name || '';
          window.__oracleWmsLpnValue = query;
          return 'ok';
        })()
    """.trimIndent()

    val CLICK_SEARCH_SCRIPT = """
        (() => {
          let field = window.__oracleWmsLpnField;
          const clean = value => (value || '').replace(/\s+/g, ' ').trim().toLowerCase();
          $CARTONES_PANEL_JS
          if (searchButton) {
            const widget = searchButton.closest('.dijitButton') || searchButton;
            if (widget.classList.contains('dijitButtonDisabled') ||
                widget.classList.contains('dijitDisabled')) {
              return 'El botón «Buscar» está deshabilitado.';
            }
            activate(widget);
            return 'ok';
          }
          const labelsBuscar = Array.from(document.querySelectorAll('.dijitButtonText'))
            .filter(element => visible(element) && clean(element.textContent) === 'buscar');
          if (labelsBuscar.length === 1) {
            const widget = labelsBuscar[0].closest('.dijitButton');
            const input = widget && widget.querySelector('input[type="button"]');
            if (input && !widget.classList.contains('dijitDisabled')) {
              input.click();
              return 'ok';
            }
          }
          const selector =
            'button,input[type="button"],input[type="submit"],[role="button"],a,[onclick],' +
            '[class*="x-btn"],[class*="button"],span,div';
          const exactNodes = expected => Array.from(document.querySelectorAll(selector))
            .filter(element => visible(element) &&
              clean(element.innerText || element.textContent || element.value) === expected);
          const clickables =
            'button,input[type="button"],input[type="submit"],[role="button"],a,[onclick],' +
            '.x-btn,.x-button,[class*="button"],[tabindex]';
          const clickTarget = element => element.closest(
            clickables
          ) || element;
          const searchNodes = exactNodes('buscar');
          const clearNodes = Array.from(document.querySelectorAll(selector)).filter(
            element => visible(element) &&
              clean(element.innerText || element.textContent || element.value) === 'borrar'
          );
          const fields = Array.from(document.querySelectorAll(
            'input:not([type="hidden"]),textarea'
          )).filter(visible);
          if (!field || !document.contains(field)) {
            field = window.__oracleWmsLpnFieldId
              ? document.getElementById(window.__oracleWmsLpnFieldId) : null;
            if (!field && window.__oracleWmsLpnFieldName) {
              field = fields.find(element =>
                element.name === window.__oracleWmsLpnFieldName
              );
            }
            if (!field && window.__oracleWmsLpnValue) {
              field = fields.find(element =>
                clean(element.value) === clean(window.__oracleWmsLpnValue)
              );
            }
          }
          const filterPanelFor = anchor => {
            for (let parent = anchor && anchor.parentElement;
                 parent && parent !== document.body; parent = parent.parentElement) {
              if (searchNodes.some(node => parent.contains(node)) &&
                  clearNodes.some(node => parent.contains(node))) return parent;
            }
            return null;
          };
          let filterPanel = filterPanelFor(field);
          if (!filterPanel) {
            const labels = Array.from(document.querySelectorAll(
              'label,[class*="label"],td,th,span,div'
            )).filter(element => visible(element) &&
              clean(element.innerText || element.textContent).replace(/[\s:*]+$/, '') ===
                'nro lpn');
            for (const label of labels) {
              filterPanel = filterPanelFor(label);
              if (filterPanel) break;
            }
          }
          if (!filterPanel) {
            return 'No pude identificar el panel de filtros para pulsar Buscar.';
          }
          const candidates = Array.from(new Set(
            searchNodes.filter(node => filterPanel.contains(node)).map(clickTarget)
          )).filter(element =>
            element.getAttribute('aria-disabled') !== 'true' && !element.disabled
          );
          const button = candidates[candidates.length - 1];
          if (!button) return 'No encontré el botón «Buscar» en el panel de filtros.';
          button.scrollIntoView({ block: 'nearest', inline: 'nearest' });
          const eventOptions = {
            view: window,
            bubbles: true,
            cancelable: true,
            detail: 1,
            button: 0
          };
          button.dispatchEvent(new MouseEvent('mousedown', eventOptions));
          button.dispatchEvent(new MouseEvent('mouseup', eventOptions));
          button.click();
          return 'ok';
        })()
    """.trimIndent()

    val FIND_ROWS_SCRIPT_TEMPLATE = """
        (() => {
          const requested = __LPN_VALUE__;
          const clean = value => (value || '').replace(/\s+/g, ' ').trim().toLowerCase();
          const searchedLpn = clean(requested).replace(/,+\s*$/, '');
          const visible = element => !!(element && element.getClientRects().length);
          const inCartones = element => {
            const view = element.closest('[name$="View.tab"]');
            return !view || view.getAttribute('name') === 'ObContainerView.tab';
          };
          const allGrids = Array.from(document.querySelectorAll('table,[role="grid"]'))
            .filter(grid => visible(grid) && inCartones(grid) &&
              clean(grid.innerText).includes('nro lpn'));
          // Solo la tabla de Cartones; si Oracle cambia su nombre, las de la pestaña.
          const named = Array.from(document.querySelectorAll('[name="ObContainerView.grid"]'))
            .find(visible);
          const namedGrids = named ? allGrids.filter(grid => named.contains(grid)) : [];
          const grids = namedGrids.length ? namedGrids : allGrids;
          if (!grids.length) return -1;
          const rows = new Set();
          let otherRows = false;
          for (const grid of grids) {
            const headerSelector = 'th,[role="columnheader"],.x-column-header';
            const headers = Array.from(grid.querySelectorAll(headerSelector)).filter(header =>
              !header.parentElement.closest(headerSelector)
            );
            const lpnColumn = headers.findIndex(header =>
              clean(header.innerText || header.textContent).includes('nro lpn')
            );
            if (lpnColumn < 0) continue;
            for (const row of grid.querySelectorAll('tr,[role="row"],.x-grid-row')) {
              const cellSelector = 'td,[role="gridcell"],.x-grid-cell';
              const cells = Array.from(row.querySelectorAll(cellSelector)).filter(cell =>
                !cell.parentElement.closest(cellSelector)
              );
              const lpnCell = cells[lpnColumn];
              const rowLpn = lpnCell
                ? clean(lpnCell.innerText || lpnCell.textContent).replace(/,+\s*$/, '')
                : '';
              if (visible(row) && rowLpn === searchedLpn) {
                rows.add(row);
              }
              if (visible(row) && rowLpn && rowLpn !== searchedLpn) otherRows = true;
            }
          }
          // Si quedan filas de otros LPN, el filtro todavía no se aplicó.
          return otherRows ? 0 : rows.size;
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
          // Primero por comando; el toque queda como respaldo si el menú no aparece.
          const state = window.__wmsExport || (window.__wmsExport = {});
          const widget = window.dijit && dijit.getEnclosingWidget(wrapper);
          if (!state.menuAt && widget && widget.openDropDown) {
            state.menuAt = Date.now();
            widget.focus();
            widget.openDropDown();
            return 'waiting-menu';
          }
          if (state.menuAt && Date.now() - state.menuAt < 1500) return 'waiting-menu';
          const rect = button.getBoundingClientRect();
          const x = rect.left + rect.width / 2;
          const y = rect.top + rect.height / 2;
          if (x < 0 || y < 0 || x >= innerWidth || y >= innerHeight) return 'waiting';
          return 'tap|' + x + '|' + y + '|' + innerWidth + '|' + innerHeight;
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
          // Se espera antes del toque de respaldo para no pedir dos veces la exportación.
          if (state.csvAt && Date.now() - state.csvAt < 5000) return 'waiting';
          const rect = button.getBoundingClientRect();
          const x = rect.left + rect.width / 2;
          const y = rect.top + rect.height / 2;
          if (x < 0 || y < 0 || x >= innerWidth || y >= innerHeight) return 'waiting';
          return 'tap|' + x + '|' + y + '|' + innerWidth + '|' + innerHeight;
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
          if (!state.okAt && input) {
            state.okAt = Date.now();
            input.click();
            return 'clicked';
          }
          if (state.okAt && Date.now() - state.okAt < 2000) return 'waiting-close';
          const rect = button.getBoundingClientRect();
          const x = rect.left + rect.width / 2;
          const y = rect.top + rect.height / 2;
          if (x < 0 || y < 0 || x >= innerWidth || y >= innerHeight) return 'waiting-button';
          return 'tap|' + x + '|' + y + '|' + innerWidth + '|' + innerHeight;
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
            state = window.__oraclePdfCellSelection = { flow, commanded: false, tapped: false };
          }
          const selected = view.getSelectedIds();
          if ((state.commanded || state.tapped) && Array.isArray(selected) &&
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
          // Primero se marca la fila con el comando probado en la consola.
          if (!state.commanded) {
            const target = Array.from(row.element.querySelectorAll('td,[role="gridcell"]'))
              .find(cell => clean(cell.innerText || cell.textContent));
            if (target) {
              $PRESS_JS
              target.scrollIntoView({ block: 'center', inline: 'nearest' });
              press(target);
              state.commanded = true;
              state.tapAt = Date.now();
              return 'waiting-for-cell-selection';
            }
          }
          // Si el comando no marcó la fila, se toca la celda como respaldo.
          if ((state.commanded || state.tapped) && Date.now() - state.tapAt < 1500) {
            return 'waiting-for-cell-selection';
          }
          const cells = Array.from(row.element.querySelectorAll('td,[role="gridcell"]'));
          for (const cell of cells) {
            if (!clean(cell.innerText || cell.textContent)) continue;
            const rect = cell.getBoundingClientRect();
            const x = rect.left + rect.width / 2;
            const y = rect.top + rect.height / 2;
            if (rect.width <= 0 || rect.height <= 0 ||
                x < 0 || y < 0 || x >= innerWidth || y >= innerHeight) continue;
            const hit = document.elementFromPoint(x, y);
            if (!hit || (hit !== cell && !cell.contains(hit))) continue;
            state.tapped = true;
            state.tapAt = Date.now();
            return 'tap|' + x + '|' + y + '|' + innerWidth + '|' + innerHeight;
          }
          row.element.scrollIntoView({ block: 'center', inline: 'nearest' });
          return 'waiting-for-visible-cell';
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
          const clean = value => String(value == null ? '' : value)
            .replace(/\s+/g, ' ').trim().toLowerCase();
          const visible = element => !!(element && element.getClientRects().length &&
            getComputedStyle(element).visibility === 'visible');
          // Primero, igual que el comando probado en la consola.
          const action = Array.from(document.querySelectorAll(
            '[name="ObContainerView.generate_packing_list"]'
          )).find(visible);
          const actionInput = action && action.querySelector('input[type="button"]');
          if (actionInput) {
            if (action.classList.contains('dijitDisabled')) return 'button-disabled';
            actionInput.click();
            return 'clicked';
          }
          const grid = Array.from(document.querySelectorAll('.lgfGridView'))
            .find(element =>
              element.getAttribute('name') === 'ObContainerView.view.ObContainerView' &&
              visible(element)
            );
          if (!grid) return 'waiting-grid';
          const selector =
            'a,button,[role="button"],[onclick],.dijitButton,.dijitButtonNode,' +
            '.x-btn,.x-button';
          const toolbarSelector =
            '.x-toolbar,[role="toolbar"],.dijitToolbar,[class*="Toolbar"]';
          const label = element =>
            clean(element.innerText || element.textContent || element.value);

          const labelNodes = Array.from(grid.querySelectorAll(
            'a,button,[role="button"],[onclick],span,div,td'
          )).filter(element => {
            if (!visible(element) || !label(element).includes('lista empaque')) return false;
            const rect = element.getBoundingClientRect();
            return rect.width > 0 && rect.height > 0;
          });
          labelNodes.sort((left, right) => {
            const leftRect = left.getBoundingClientRect();
            const rightRect = right.getBoundingClientRect();
            return leftRect.width * leftRect.height -
              rightRect.width * rightRect.height;
          });
          const labelNode = labelNodes[0] || null;
          const toolbar = labelNode
            ? labelNode.closest(toolbarSelector)
            : Array.from(grid.querySelectorAll(toolbarSelector)).find(element =>
                visible(element) &&
                /transp\s*lpn|lista empaque|demanifest/.test(label(element))
              );
          const scope = toolbar && grid.contains(toolbar) ? toolbar : grid;
          const clickArrow = () => {
            const moveRight = Array.from(grid.querySelectorAll('[id="moveRightBtn"]'))
              .find(element => {
                if (!visible(element)) return false;
                const rect = element.getBoundingClientRect();
                const x = rect.left + rect.width / 2;
                const y = rect.top + rect.height / 2;
                const hit = document.elementFromPoint(x, y);
                return rect.width > 0 && rect.height > 0 &&
                  x >= 0 && y >= 0 && x < window.innerWidth && y < window.innerHeight &&
                  hit && (element === hit || element.contains(hit));
              });
            if (moveRight) {
              if (moveRight.disabled ||
                  moveRight.getAttribute('aria-disabled') === 'true') return false;
              const rect = moveRight.getBoundingClientRect();
              const x = rect.left + rect.width / 2;
              const y = rect.top + rect.height / 2;
              if (rect.width > 0 && rect.height > 0 &&
                  x >= 0 && y >= 0 && x < window.innerWidth && y < window.innerHeight) {
                return 'advance|' + x + '|' + y + '|' +
                  window.innerWidth + '|' + window.innerHeight;
              }
            }

            const arrows = Array.from(scope.querySelectorAll(
              'button,a,input,[role="button"],[onclick],[class*="scroll"],' +
              '[class*="scroller"],[aria-label],[title],span,div'
            )).filter(element => {
              if (!visible(element)) return false;
              const text = label(element);
              const attributes = [
                element.id,
                String(element.className || ''),
                element.getAttribute('aria-label'),
                element.getAttribute('title'),
                element.getAttribute('data-qtip')
              ].join(' ').toLowerCase();
              return /^(»|≫|>>|›)$/.test(text) ||
                /toolbar.*(right|next)|(right|next).*toolbar|scroll.*right|right.*scroll|scroller.*right|right.*scroller/.test(attributes);
            });
            const arrow = arrows[0];
            if (!arrow) return false;
            const target = arrow.closest(selector) || arrow;
            const rect = target.getBoundingClientRect();
            const x = rect.left + rect.width / 2;
            const y = rect.top + rect.height / 2;
            if (x < 0 || y < 0 || x >= window.innerWidth || y >= window.innerHeight) {
              return false;
            }
            return 'advance|' + x + '|' + y + '|' +
              window.innerWidth + '|' + window.innerHeight;
          };

          if (!labelNode) {
            return clickArrow() || 'waiting';
          }

          const control = labelNode.closest(selector) || labelNode;
          const button = labelNode.closest('.dijitButtonContents,[role="button"],button');
          const buttonWidget = button && button.id && window.dijit &&
            typeof window.dijit.byId === 'function' && window.dijit.byId(button.id);
          const wrapper = labelNode.closest('.dijitButton');
          if (!button || button.getAttribute('aria-disabled') === 'true' ||
              button.disabled || (buttonWidget && buttonWidget.disabled) ||
              (wrapper && wrapper.classList.contains('dijitDisabled'))) {
            return 'button-disabled';
          }
          if (button.getAttribute('aria-disabled') !== 'false' &&
              !(buttonWidget && buttonWidget.disabled === false) &&
              button.disabled !== false) return 'button-state-unknown';
          const rect = control.getBoundingClientRect();
          if (rect.width <= 0 || rect.height <= 0) return 'waiting';
          const x = rect.left + rect.width / 2;
          const y = rect.top + rect.height / 2;
          const insideViewport =
            x >= 0 && y >= 0 && x < window.innerWidth && y < window.innerHeight;
          const hit = insideViewport ? document.elementFromPoint(x, y) : null;
          let clippedHorizontally = false;
          for (let ancestor = control.parentElement;
               ancestor && ancestor !== document.body;
               ancestor = ancestor.parentElement) {
            const overflowX = window.getComputedStyle(ancestor).overflowX;
            if (!/^(auto|scroll|hidden|clip)$/.test(overflowX)) continue;
            const clip = ancestor.getBoundingClientRect();
            if (rect.left < clip.left || rect.right > clip.right) {
              clippedHorizontally = true;
              break;
            }
          }
          const centerVisible = !!(hit && control.contains(hit));
          if (!insideViewport || clippedHorizontally || !centerVisible) {
            return clickArrow() || 'waiting';
          }

          const actionNode = control.closest('[id*="ActionRunClientMethod"]') ||
            labelNode.closest('[id*="ActionRunClientMethod"]');
          const actionWidget = actionNode && window.dijit &&
            typeof window.dijit.byId === 'function' && window.dijit.byId(actionNode.id);
          const buttonContents = labelNode.closest('.dijitButtonContents');
          if (buttonContents) {
            buttonContents.dispatchEvent(new MouseEvent('click', {
              view: window, bubbles: true, cancelable: true, detail: 1,
              button: 0, clientX: x, clientY: y
            }));
          } else if (actionWidget && typeof actionWidget.executeAction === 'function') {
            actionWidget.executeAction(new MouseEvent('click', {
              view: window, bubbles: true, cancelable: true, detail: 1,
              button: 0, clientX: x, clientY: y
            }));
          } else if (typeof control.click === 'function') {
            control.click();
          } else {
            return 'waiting';
          }
          return 'clicked';
        })()
    """.trimIndent()
}