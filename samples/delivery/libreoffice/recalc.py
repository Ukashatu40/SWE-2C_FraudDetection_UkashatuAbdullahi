"""Opens a workbook in LibreOffice, recalculates every formula and saves it with the values: recalc.py <in.xlsx> <out.xlsx>."""
import os
import subprocess
import sys
import time

import uno
from com.sun.star.beans import PropertyValue


def prop(name, value):
    p = PropertyValue()
    p.Name, p.Value = name, value
    return p


def main(src, dst):
    office = subprocess.Popen(["soffice", "-env:UserInstallation=file:///tmp/lo-profile", "--headless", "--norestore", "--nologo",
                               "--accept=socket,host=127.0.0.1,port=2002;urp;"])
    resolver = uno.getComponentContext().ServiceManager.createInstanceWithContext("com.sun.star.bridge.UnoUrlResolver", uno.getComponentContext())
    for _ in range(120):
        try:
            ctx = resolver.resolve("uno:socket,host=127.0.0.1,port=2002;urp;StarOffice.ComponentContext")
            break
        except Exception:  # noqa: BLE001 - office still starting
            time.sleep(0.5)
    else:
        sys.exit("LibreOffice did not start")
    desktop = ctx.ServiceManager.createInstanceWithContext("com.sun.star.frame.Desktop", ctx)
    doc = desktop.loadComponentFromURL(uno.systemPathToFileUrl(os.path.abspath(src)), "_blank", 0, (prop("Hidden", True),))
    doc.calculateAll()
    doc.storeToURL(uno.systemPathToFileUrl(os.path.abspath(dst)), (prop("FilterName", "Calc MS Excel 2007 XML"),))
    doc.close(True)
    try:
        desktop.terminate()
    except Exception:  # noqa: BLE001 - the bridge closes while terminating
        pass
    office.wait(timeout=30)


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
