(function () {
  const h = React.createElement;
  const { useEffect, useMemo, useRef, useState } = React;

  const emptyMenu = { categories: [] };
  const emptyOrders = { orders: [] };
  let csrfToken = "";
  let csrfHeaderName = "X-XSRF-TOKEN";

  function money(value) {
    return new Intl.NumberFormat("es-AR", {
      style: "currency",
      currency: "ARS",
      maximumFractionDigits: 0,
    }).format(Number(value || 0));
  }

  async function ensureCsrf(force = false) {
    if (csrfToken && !force) return csrfToken;
    const response = await fetch("/api/csrf", { credentials: "same-origin" });
    if (!response.ok) throw new Error("No se pudo iniciar la sesion segura");
    const data = await response.json();
    csrfToken = data.token;
    csrfHeaderName = data.headerName;
    return csrfToken;
  }

  async function api(path, options = {}) {
    const method = options.method || "GET";
    const headers = {};
    let body;

    if (method !== "GET" && method !== "HEAD") {
      headers[csrfHeaderName] = await ensureCsrf();
    }
    if (options.form) {
      headers["Content-Type"] = "application/x-www-form-urlencoded;charset=UTF-8";
      body = new URLSearchParams(options.form).toString();
    } else if (options.body) {
      headers["Content-Type"] = "application/json";
      body = JSON.stringify(options.body);
    }

    const response = await fetch(path, {
      method,
      headers,
      body,
      credentials: "same-origin",
    });
    const data = await response.json().catch(() => null);
    if (!response.ok) {
      const error = new Error(data?.error || "Error de servidor");
      error.status = response.status;
      throw error;
    }
    return data;
  }

  function App() {
    const [session, setSession] = useState(undefined);
    const [menu, setMenu] = useState(emptyMenu);
    const [orders, setOrders] = useState(emptyOrders);
    const [toast, setToast] = useState("");
    const [notificationTick, setNotificationTick] = useState(0);

    useEffect(() => {
      async function restoreSession() {
        try {
          await ensureCsrf();
          setSession(await api("/api/session"));
        } catch (error) {
          if (error.status === 401) {
            setSession(null);
            return;
          }
          setToast(error.message);
          setSession(null);
        }
      }
      restoreSession();
    }, []);

    useEffect(() => {
      if (!session) return;
      Promise.all([refreshMenu(), refreshOrders()]).catch((error) => {
        if (error.status === 401) {
          setSession(null);
          return;
        }
        setToast(error.message);
      });

      const events = new EventSource("/api/events");
      events.addEventListener("menu", (event) => setMenu(JSON.parse(event.data)));
      events.addEventListener("orders", (event) => setOrders(JSON.parse(event.data)));
      events.addEventListener("notification", () => setNotificationTick((tick) => tick + 1));
      return () => events.close();
    }, [session]);

    useEffect(() => {
      if (!toast) return;
      const id = window.setTimeout(() => setToast(""), 2600);
      return () => window.clearTimeout(id);
    }, [toast]);

    async function refreshMenu() {
      setMenu(await api("/api/menu"));
    }

    async function refreshOrders() {
      setOrders(await api("/api/orders"));
    }

    function saveSession(nextSession) {
      setSession(nextSession);
    }

    async function logout() {
      try {
        await api("/api/logout", { method: "POST" });
      } finally {
        csrfToken = "";
        setSession(null);
        setMenu(emptyMenu);
        setOrders(emptyOrders);
      }
    }

    if (session === undefined) {
      return h(
        "main",
        { className: "login-screen" },
        h("div", { className: "login-panel" }, h("div", { className: "brand" }, h("span", { className: "brand-mark" }, "T"), h("span", null, "Tabi")), h("p", null, "Iniciando sesion segura..."))
      );
    }

    if (!session) {
      return h(Login, { onLogin: saveSession });
    }

    return h(
      "div",
      { className: "app-shell" },
      h(Topbar, { session, onLogout: logout }),
      session.role === "MANAGER" &&
        h(ManagerDashboard, { menu, onMenuChanged: setMenu, setToast }),
      session.role === "WAITER" &&
        h(WaiterDashboard, { menu, orders, onOrdersChanged: setOrders, setToast }),
      session.role === "COOK" &&
        h(CookDashboard, { orders, notificationTick, onOrdersChanged: setOrders, setToast }),
      toast && h("div", { className: "toast" }, toast)
    );
  }

  function Login({ onLogin }) {
    const [username, setUsername] = useState("gerente");
    const [password, setPassword] = useState("1234");
    const [error, setError] = useState("");
    const [loading, setLoading] = useState(false);

    async function submit(event) {
      event.preventDefault();
      setLoading(true);
      setError("");
      try {
        const session = await api("/api/login", {
          method: "POST",
          form: { username, password },
        });
        await ensureCsrf(true);
        onLogin(session);
      } catch (err) {
        setError(err.message);
      } finally {
        setLoading(false);
      }
    }

    return h(
      "main",
      { className: "login-screen" },
      h(
        "form",
        { className: "login-panel form-stack", onSubmit: submit },
        h("div", { className: "brand" }, h("span", { className: "brand-mark" }, "T"), h("span", null, "Tabi")),
        h("div", null, h("h1", null, "Operacion de restaurante"), h("p", null, "Usuarios de prueba: gerente, mesero, cocinero. Contrasena: 1234.")),
        error && h("div", { className: "error" }, error),
        h(TextField, { label: "Usuario", value: username, onChange: setUsername, autoFocus: true }),
        h(TextField, { label: "Contrasena", value: password, onChange: setPassword, type: "password" }),
        h("button", { className: "primary-btn", disabled: loading }, loading ? "Ingresando..." : "Ingresar")
      )
    );
  }

  function Topbar({ session, onLogout }) {
    return h(
      "header",
      { className: "topbar" },
      h("div", { className: "brand" }, h("span", { className: "brand-mark" }, "T"), h("span", null, "Tabi")),
      h(
        "div",
        { className: "topbar-actions" },
        h("span", null, session.displayName),
        h("button", { className: "ghost-btn", onClick: onLogout }, "Salir")
      )
    );
  }

  function ManagerDashboard({ menu, onMenuChanged, setToast }) {
    const [selectedCategoryId, setSelectedCategoryId] = useState("");
    const [showCategoryForm, setShowCategoryForm] = useState(false);
    const [categoryName, setCategoryName] = useState("");
    const [productName, setProductName] = useState("");
    const [price, setPrice] = useState("");
    const [ingredients, setIngredients] = useState([{ name: "", quantity: "", unit: "g" }]);
    const [error, setError] = useState("");

    const categories = menu.categories || [];
    const selectedCategory = categories.find((category) => category.id === selectedCategoryId) || categories[0];

    useEffect(() => {
      if (!selectedCategoryId && categories[0]) {
        setSelectedCategoryId(categories[0].id);
      }
    }, [categories, selectedCategoryId]);

    async function addCategory(event) {
      event.preventDefault();
      setError("");
      try {
        const nextMenu = await api("/api/categories", {
          method: "POST",
          body: { name: categoryName },
        });
        onMenuChanged(nextMenu);
        setSelectedCategoryId(nextMenu.categories[nextMenu.categories.length - 1]?.id || "");
        setCategoryName("");
        setShowCategoryForm(false);
        setToast("Categoria agregada");
      } catch (err) {
        setError(err.message);
      }
    }

    async function addProduct(event) {
      event.preventDefault();
      if (!selectedCategory) return;
      setError("");
      try {
        const cleanIngredients = ingredients
          .filter((ingredient) => ingredient.name.trim())
          .map((ingredient) => ({
            name: ingredient.name,
            quantity: Number(ingredient.quantity),
            unit: ingredient.unit,
          }));
        const nextMenu = await api("/api/products", {
          method: "POST",
          body: {
            categoryId: selectedCategory.id,
            name: productName,
            price: Number(price),
            ingredients: cleanIngredients,
          },
        });
        onMenuChanged(nextMenu);
        setProductName("");
        setPrice("");
        setIngredients([{ name: "", quantity: "", unit: "g" }]);
        setToast("Producto agregado al menu");
      } catch (err) {
        setError(err.message);
      }
    }

    function updateIngredient(index, key, value) {
      setIngredients((current) =>
        current.map((ingredient, itemIndex) =>
          itemIndex === index ? { ...ingredient, [key]: value } : ingredient
        )
      );
    }

    return h(
      "div",
      { className: "layout" },
      h(
        "aside",
        { className: "sidebar" },
        h(
          "div",
          { className: "category-add-zone" },
          showCategoryForm
            ? h(
                "form",
                { className: "inline-form", onSubmit: addCategory },
                h(TextField, { label: "Nueva categoria", value: categoryName, onChange: setCategoryName, autoFocus: true }),
                h("button", { className: "primary-btn" }, "Guardar"),
                h("button", { type: "button", className: "secondary-btn", onClick: () => setShowCategoryForm(false) }, "Cancelar")
              )
            : h(
                "div",
                { className: "category-add-inner" },
                h("div", null, "Categorias"),
                h("button", { className: "large-plus", title: "Agregar categoria", onClick: () => setShowCategoryForm(true) }, "+")
              )
        ),
        h(
          "div",
          { className: "category-list" },
          categories.length === 0 && h("div", { className: "empty" }, "Aun no hay categorias."),
          categories.map((category) =>
            h(
              "button",
              {
                key: category.id,
                className: "category-item" + (selectedCategory?.id === category.id ? " active" : ""),
                onClick: () => setSelectedCategoryId(category.id),
              },
              category.name,
              h("span", { className: "pill", style: { float: "right" } }, category.products.length)
            )
          )
        )
      ),
      h(
        "main",
        { className: "main" },
        error && h("div", { className: "error" }, error),
        h(
          "div",
          { className: "manager-grid" },
          h(
            "section",
            { className: "panel" },
            h("h2", { className: "section-title" }, "Agregar producto"),
            selectedCategory
              ? h(
                  "form",
                  { className: "form-stack", onSubmit: addProduct },
                  h("div", { className: "muted" }, "Categoria: ", selectedCategory.name),
                  h(TextField, { label: "Nombre del plato", value: productName, onChange: setProductName }),
                  h(TextField, { label: "Precio por unidad", value: price, onChange: setPrice, type: "number", min: "0", step: "1" }),
                  h("div", { className: "field" }, h("label", null, "Ingredientes y medidas")),
                  ingredients.map((ingredient, index) =>
                    h(
                      "div",
                      { className: "ingredient-row", key: index },
                      h("input", {
                        placeholder: "Ingrediente",
                        value: ingredient.name,
                        onChange: (event) => updateIngredient(index, "name", event.target.value),
                      }),
                      h("input", {
                        placeholder: "Cant.",
                        type: "number",
                        min: "0",
                        step: "0.1",
                        value: ingredient.quantity,
                        onChange: (event) => updateIngredient(index, "quantity", event.target.value),
                      }),
                      h("input", {
                        placeholder: "Unidad",
                        value: ingredient.unit,
                        onChange: (event) => updateIngredient(index, "unit", event.target.value),
                      }),
                      h(
                        "button",
                        {
                          type: "button",
                          className: "icon-btn",
                          title: "Quitar ingrediente",
                          onClick: () => setIngredients((current) => current.filter((_, itemIndex) => itemIndex !== index)),
                          disabled: ingredients.length === 1,
                        },
                        "x"
                      )
                    )
                  ),
                  h("button", { type: "button", className: "secondary-btn", onClick: () => setIngredients((current) => [...current, { name: "", quantity: "", unit: "g" }]) }, "+ Ingrediente"),
                  h("button", { className: "primary-btn" }, "Agregar al menu")
                )
              : h("div", { className: "empty" }, "Primero agrega una categoria desde la izquierda.")
          ),
          h(
            "section",
            { className: "panel" },
            h("h2", { className: "section-title" }, selectedCategory ? selectedCategory.name : "Menu"),
            selectedCategory && selectedCategory.products.length === 0 && h("div", { className: "empty" }, "Esta categoria todavia no tiene productos."),
            h(
              "div",
              { className: "product-list" },
              selectedCategory?.products.map((product) =>
                h(
                  "article",
                  { className: "product-item", key: product.id },
                  h("div", { className: "price-line" }, h("strong", null, product.name), h("span", { className: "pill" }, money(product.price))),
                  h(
                    "p",
                    { className: "muted" },
                    product.ingredients.map((ingredient) => `${ingredient.quantity} ${ingredient.unit} ${ingredient.name}`).join(" · ")
                  )
                )
              )
            )
          )
        )
      )
    );
  }

  function WaiterDashboard({ menu, orders, onOrdersChanged, setToast }) {
    const [type, setType] = useState("INDOOR");
    const [customerName, setCustomerName] = useState("");
    const [quantities, setQuantities] = useState({});
    const [error, setError] = useState("");
    const categories = menu.categories || [];

    const selectedItems = useMemo(() => {
      const products = categories.flatMap((category) => category.products);
      return products
        .map((product) => ({ product, quantity: Number(quantities[product.id] || 0) }))
        .filter((item) => item.quantity > 0);
    }, [categories, quantities]);

    const total = selectedItems.reduce((sum, item) => sum + Number(item.product.price) * item.quantity, 0);

    function bump(productId, delta) {
      setQuantities((current) => {
        const next = Math.max(0, Number(current[productId] || 0) + delta);
        return { ...current, [productId]: next };
      });
    }

    async function createOrder(event) {
      event.preventDefault();
      setError("");
      try {
        const nextOrders = await api("/api/orders", {
          method: "POST",
          body: {
            type,
            customerName,
            items: selectedItems.map((item) => ({ productId: item.product.id, quantity: item.quantity })),
          },
        });
        onOrdersChanged(nextOrders);
        setQuantities({});
        setCustomerName("");
        setToast("Pedido enviado a cocina");
      } catch (err) {
        setError(err.message);
      }
    }

    return h(
      "div",
      { className: "layout" },
      h(
        "aside",
        { className: "sidebar" },
        h("h2", { className: "section-title" }, "Iniciar pedido"),
        h(
          "form",
          { className: "form-stack", onSubmit: createOrder },
          h(
            "div",
            { className: "segmented" },
            h("button", { type: "button", className: type === "INDOOR" ? "active" : "", onClick: () => setType("INDOOR") }, "Indoor"),
            h("button", { type: "button", className: type === "TAKE_AWAY" ? "active" : "", onClick: () => setType("TAKE_AWAY") }, "Take away")
          ),
          type === "TAKE_AWAY" &&
            h(TextField, { label: "Nombre de quien retira", value: customerName, onChange: setCustomerName }),
          h("div", { className: "row" }, h("span", { className: "muted" }, "Items"), h("strong", null, selectedItems.length)),
          h("div", { className: "row" }, h("span", { className: "muted" }, "Total"), h("span", { className: "total" }, money(total))),
          error && h("div", { className: "error" }, error),
          h("button", { className: "primary-btn", disabled: selectedItems.length === 0 }, "Enviar a cocina")
        ),
        h("h3", null, "Pedidos recientes"),
        h(
          "div",
          { className: "recent-list" },
          [...(orders.orders || [])]
            .reverse()
            .slice(0, 8)
            .map((order) =>
              h("div", { className: "recent-item", key: order.id }, h("strong", null, order.label), h("small", null, order.status === "OPEN" ? "En cocina" : "Finalizado"))
            )
        )
      ),
      h(
        "main",
        { className: "main" },
        h(
          "div",
          { className: "waiter-grid" },
          h(
            "section",
            null,
            h("h2", { className: "section-title" }, "Menu"),
            categories.length === 0 && h("div", { className: "empty" }, "El gerente todavia no cargo productos."),
            categories.map((category) =>
              h(
                "div",
                { className: "menu-category", key: category.id },
                h("h3", null, category.name),
                h(
                  "div",
                  { className: "menu-list" },
                  category.products.map((product) =>
                    h(
                      "article",
                      { className: "menu-item", key: product.id },
                      h("div", null, h("strong", null, product.name), h("div", { className: "muted" }, money(product.price))),
                      h(
                        "div",
                        { className: "stepper" },
                        h("button", { type: "button", onClick: () => bump(product.id, -1), title: "Restar" }, "-"),
                        h("output", null, quantities[product.id] || 0),
                        h("button", { type: "button", onClick: () => bump(product.id, 1), title: "Sumar" }, "+")
                      )
                    )
                  )
                )
              )
            )
          ),
          h(
            "section",
            { className: "panel" },
            h("h2", { className: "section-title" }, "Seleccion"),
            selectedItems.length === 0 && h("div", { className: "empty" }, "Selecciona productos del menu."),
            selectedItems.map((item) =>
              h("div", { className: "product-item", key: item.product.id }, h("div", { className: "quantity-line" }, h("strong", null, `${item.quantity}x ${item.product.name}`), h("span", null, money(Number(item.product.price) * item.quantity))))
            )
          )
        )
      )
    );
  }

  function CookDashboard({ orders, notificationTick, onOrdersChanged, setToast }) {
    const [index, setIndex] = useState(0);
    const [soundEnabled, setSoundEnabled] = useState(false);
    const [error, setError] = useState("");
    const audioRef = useRef(null);
    const soundEnabledRef = useRef(false);
    const swipeStartRef = useRef(null);

    const openOrders = useMemo(
      () => (orders.orders || []).filter((order) => order.status === "OPEN"),
      [orders]
    );
    const cards = useMemo(
      () =>
        openOrders.flatMap((order) =>
          order.items.map((item) => ({
            order,
            item,
          }))
        ),
      [openOrders]
    );
    const current = cards[index] || null;

    useEffect(() => {
      if (index > Math.max(cards.length - 1, 0)) {
        setIndex(Math.max(cards.length - 1, 0));
      }
    }, [cards.length, index]);

    useEffect(() => {
      if (notificationTick > 0) {
        beep();
      }
    }, [notificationTick]);

    async function enableSound() {
      audioRef.current = audioRef.current || new (window.AudioContext || window.webkitAudioContext)();
      await audioRef.current.resume();
      soundEnabledRef.current = true;
      setSoundEnabled(true);
      beep();
    }

    function beep() {
      const ctx = audioRef.current;
      if (!ctx || !soundEnabledRef.current) return;
      const oscillator = ctx.createOscillator();
      const gain = ctx.createGain();
      oscillator.type = "square";
      oscillator.frequency.setValueAtTime(880, ctx.currentTime);
      oscillator.frequency.setValueAtTime(660, ctx.currentTime + 0.12);
      gain.gain.setValueAtTime(0.0001, ctx.currentTime);
      gain.gain.exponentialRampToValueAtTime(0.2, ctx.currentTime + 0.02);
      gain.gain.exponentialRampToValueAtTime(0.0001, ctx.currentTime + 0.32);
      oscillator.connect(gain);
      gain.connect(ctx.destination);
      oscillator.start();
      oscillator.stop(ctx.currentTime + 0.34);
    }

    function move(delta) {
      if (cards.length === 0) return;
      setIndex((currentIndex) => Math.min(cards.length - 1, Math.max(0, currentIndex + delta)));
    }

    function goToOrder(orderId) {
      const targetIndex = cards.findIndex((card) => card.order.id === orderId);
      if (targetIndex >= 0) setIndex(targetIndex);
    }

    async function completeCurrentOrder() {
      if (!current) return;
      setError("");
      try {
        const nextOrders = await api(`/api/orders/${current.order.id}/complete`, { method: "POST" });
        onOrdersChanged(nextOrders);
        setToast("Pedido finalizado");
      } catch (err) {
        setError(err.message);
      }
    }

    function onPointerDown(event) {
      swipeStartRef.current = event.clientX;
    }

    function onPointerUp(event) {
      if (swipeStartRef.current == null) return;
      const diff = event.clientX - swipeStartRef.current;
      swipeStartRef.current = null;
      if (Math.abs(diff) < 50) return;
      move(diff > 0 ? 1 : -1);
    }

    return h(
      "div",
      { className: "layout kitchen-layout" },
      h(
        "aside",
        { className: "sidebar" },
        h("h2", { className: "section-title" }, "Pedidos"),
        h(
          "div",
          { className: "order-list" },
          openOrders.length === 0 && h("div", { className: "empty" }, "Sin pedidos activos."),
          openOrders.map((order) =>
            h(
              "button",
              {
                className: "order-list-item" + (current?.order.id === order.id ? " active" : ""),
                key: order.id,
                onClick: () => goToOrder(order.id),
              },
              h("strong", null, order.label),
              h("small", null, `${order.items.length} plato(s)`)
            )
          )
        )
      ),
      h(
        "main",
        { className: "main kitchen-main" },
        h(
          "div",
          { className: "kitchen-toolbar" },
          h("div", null, h("h2", { className: "section-title" }, "Cocina"), h("span", { className: "muted" }, `${cards.length} plato(s) pendientes`)),
          h("button", { className: "secondary-btn", onClick: enableSound }, soundEnabled ? "Sonido activo" : "Activar sonido")
        ),
        error && h("div", { className: "error" }, error),
        current
          ? h(
              "section",
              {
                className: "cook-card",
                onPointerDown,
                onPointerUp,
              },
              h("div", { className: "cook-card-header" }, h("span", null, current.order.label), h("span", null, `${index + 1} / ${cards.length}`)),
              h(
                "div",
                { className: "cook-card-body" },
                h("h1", { className: "dish-title" }, current.item.productName),
                h("p", { className: "dish-qty" }, `Cantidad Platos: ${current.item.quantity}`),
                h(
                  "ul",
                  { className: "ingredient-list" },
                  current.item.ingredients.map((ingredient) =>
                    h("li", { key: ingredient.id }, `${ingredient.quantity} ${ingredient.unit} ${ingredient.name}`)
                  )
                )
              ),
              h(
                "div",
                { className: "cook-card-footer" },
                h("button", { className: "arrow-btn", onClick: () => move(-1), title: "Anterior" }, "<"),
                h("button", { className: "success-btn", onClick: completeCurrentOrder }, "Finalizar pedido"),
                h("button", { className: "arrow-btn", onClick: () => move(1), title: "Siguiente" }, ">")
              )
            )
          : h("section", { className: "done-state" }, "Todo listo")
      )
    );
  }

  function TextField({ label, value, onChange, type = "text", autoFocus = false, min, step }) {
    return h(
      "div",
      { className: "field" },
      h("label", null, label),
      h("input", {
        value,
        type,
        autoFocus,
        min,
        step,
        onChange: (event) => onChange(event.target.value),
      })
    );
  }

  ReactDOM.createRoot(document.getElementById("root")).render(h(App));
})();
