package app.foldreader.core

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.io.File
import java.util.Locale

object EpubBookParser {
    fun parse(file: File): EpubPackage = EpubArchive(file).use { parse(it) }

    fun parse(archive: EpubArchive): EpubPackage {
        val containerText = archive.readText("META-INF/container.xml")
            ?: throw IllegalArgumentException("EPUB is missing META-INF/container.xml")
        val container = parseXml(containerText)
        val rootfile = container.getAllElements().firstOrNull { it.localTagName() == "rootfile" }
        val declaredPath = rootfile?.attributeLocal("full-path")?.takeIf(String::isNotBlank)
        val declaredOpfPath = declaredPath?.let(EpubPath::normalize)
        val opfPath = declaredOpfPath?.let { declared ->
            archive.listEntries().firstOrNull { it == declared || it.equals(declared, ignoreCase = true) }
        }
            ?: findFallbackOpfPath(archive)
            ?: throw IllegalArgumentException("EPUB does not contain a package document")
        val opfText = archive.readText(opfPath)
            ?: throw IllegalArgumentException("EPUB package document not found: $opfPath")
        val opf = parseXml(opfText)
        val metadataElement = opf.getAllElements().firstOrNull { it.localTagName() == "metadata" }
        val metadataScope = metadataElement ?: opf

        val manifestElement = opf.getAllElements().firstOrNull { it.localTagName() == "manifest" }
        val manifest = linkedMapOf<String, ManifestItem>()
        manifestElement?.descendantsByLocalName("item")?.forEach { item ->
            val id = item.attributeLocal("id").trim()
            if (id.isEmpty()) return@forEach
            val href = item.attributeLocal("href")
            val resolvedHref = archive.resolveRelative(opfPath, href)
            val mediaType = item.attributeLocal("media-type").trim()
            val properties = item.attributeTokens("properties")
            manifest[id] = ManifestItem(
                id = id,
                href = resolvedHref,
                mediaType = mediaType,
                properties = properties,
            )
        }

        val spineElement = opf.getAllElements().firstOrNull { it.localTagName() == "spine" }
        val spineTocId = spineElement?.attributeLocal("toc")?.trim().orEmpty()
        val spine = spineElement
            ?.descendantsByLocalName("itemref")
            ?.mapNotNull { itemref ->
                val idRef = itemref.attributeLocal("idref").trim()
                if (idRef.isEmpty()) return@mapNotNull null
                val manifestItem = manifest[idRef]
                SpineItem(
                    idRef = idRef,
                    href = manifestItem?.href.orEmpty(),
                    mediaType = manifestItem?.mediaType.orEmpty(),
                    linear = !itemref.attributeLocal("linear").trim().equals("no", ignoreCase = true),
                    index = 0,
                )
            }
            ?.mapIndexed { index, spineItem -> spineItem.copy(index = index) }
            .orEmpty()

        val title = metadataScope.descendantsByLocalName("title")
            .firstOrNull()?.text()?.trim().orEmpty()
        val authors = metadataScope.descendantsByLocalName("creator")
            .map { it.text().trim() }
            .filter(String::isNotEmpty)
            .distinct()
        val language = metadataScope.descendantsByLocalName("language")
            .firstOrNull()?.text()?.trim().orEmpty()
        val identifiers = metadataScope.descendantsByLocalName("identifier")
        val uniqueId = opf.getAllElements().firstOrNull { it.localTagName() == "package" }
            ?.attributeLocal("unique-identifier")
            ?.trim()
        val identifier = identifiers.firstOrNull { element ->
            uniqueId?.isNotEmpty() == true && element.attributeLocal("id") == uniqueId
        }?.text()?.trim()
            ?.takeIf(String::isNotEmpty)
            ?: identifiers.firstOrNull()?.text()?.trim().orEmpty()
        val description = metadataScope.descendantsByLocalName("description")
            .firstOrNull()?.text()?.trim().orEmpty()

        val coverHref = findCoverHref(metadataScope, manifest, opfPath)
        val metadata = EpubMetadata(
            title = title,
            authors = authors,
            language = language,
            identifier = identifier,
            description = description,
            coverHref = coverHref,
        )

        val packageWithoutToc = EpubPackage(
            metadata = metadata,
            opfPath = opfPath,
            manifest = manifest,
            spine = spine,
            toc = emptyList(),
        )
        val toc = parseToc(archive, packageWithoutToc, spineTocId)
        return packageWithoutToc.copy(toc = toc)
    }

    private fun parseXml(text: String): Document =
        Jsoup.parse(text, "", Parser.xmlParser())

    private fun findFallbackOpfPath(archive: EpubArchive): String? {
        val preferred = listOf("content.opf", "OEBPS/content.opf", "OPS/content.opf")
        for (candidate in preferred) {
            archive.listEntries().firstOrNull { it.equals(candidate, ignoreCase = true) }?.let { return it }
        }
        return archive.listEntries()
            .filter { it.endsWith(".opf", ignoreCase = true) }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it })
            .firstOrNull()
    }

    private fun findCoverHref(metadata: Element, manifest: Map<String, ManifestItem>, opfPath: String): String? {
        manifest.values.firstOrNull { item ->
            item.properties.any { it.equals("cover-image", ignoreCase = true) }
        }?.href?.let { return it }

        metadata.descendantsByLocalName("meta").forEach { meta ->
            val name = meta.attributeLocal("name").trim()
            if (name.equals("cover", ignoreCase = true)) {
                val id = meta.attributeLocal("content").trim()
                manifest[id]?.href?.let { return it }
                manifest.entries.firstOrNull { it.key.equals(id, ignoreCase = true) }?.value?.href?.let { return it }
                manifest.values.firstOrNull { it.href.equals(EpubPath.resolve(opfPath, id), ignoreCase = true) }?.href?.let { return it }
            }
            val property = meta.attributeLocal("property").trim()
            if (property.equals("cover-image", ignoreCase = true)) {
                val content = meta.attributeLocal("content").trim()
                manifest[content]?.href?.let { return it }
                content.takeIf(String::isNotEmpty)?.let { return EpubPath.resolve(opfPath, it) }
            }
        }

        return manifest.values.firstOrNull { item ->
            val type = item.mediaType.lowercase(Locale.ROOT)
            val id = item.id.lowercase(Locale.ROOT)
            val href = item.href.lowercase(Locale.ROOT)
            type.startsWith("image/") && (id.contains("cover") || href.contains("cover"))
        }?.href
    }

    private fun parseToc(archive: EpubArchive, pkg: EpubPackage, spineTocId: String): List<TocNode> {
        val navItem = pkg.manifest.values.firstOrNull { item ->
            item.properties.any { it.equals("nav", ignoreCase = true) }
        }
        if (navItem != null) {
            val navNodes = parseNav(archive, navItem.href, pkg)
            if (navNodes.isNotEmpty()) return navNodes
        }

        val ncxItem = pkg.manifest[spineTocId]
            ?: pkg.manifest.values.firstOrNull {
                it.mediaType.equals("application/x-dtbncx+xml", ignoreCase = true)
            }
        if (ncxItem != null) {
            val ncxNodes = parseNcx(archive, ncxItem.href, pkg)
            if (ncxNodes.isNotEmpty()) return ncxNodes
        }

        return pkg.spine.map { spineItem ->
            TocNode(
                title = EpubPath.basename(spineItem.href).substringBeforeLast('.'),
                href = spineItem.href,
                spineIndex = spineItem.index,
            )
        }
    }

    private fun parseNav(archive: EpubArchive, navHref: String, pkg: EpubPackage): List<TocNode> {
        val text = archive.readText(navHref) ?: return emptyList()
        val document = Jsoup.parse(text, navHref, Parser.htmlParser())
        val nav = document.getAllElements().firstOrNull { element ->
            element.localTagName() == "nav" &&
                (element.attributeTokens("type").contains("toc") ||
                    element.attributeTokens("epub:type").contains("toc") ||
                    element.attributeLocal("epub:type").split(Regex("\\s+")).any { it.equals("toc", true) })
        } ?: document.getAllElements().firstOrNull { it.localTagName() == "nav" }
            ?: return emptyList()
        val spineByHref = spineIndexMap(pkg.spine)
        val list = nav.children().firstOrNull { it.localTagName() == "ol" }
            ?: nav.descendantsByLocalName("ol").firstOrNull()
            ?: return emptyList()
        return parseNavList(list, navHref, spineByHref)
    }

    private fun parseNavList(
        list: Element,
        baseHref: String,
        spineByHref: Map<String, Int>,
    ): List<TocNode> {
        return list.children()
            .filter { it.localTagName() == "li" }
            .mapNotNull { li ->
                val link = li.children().firstOrNull { it.localTagName() == "a" }
                    ?: li.descendantsByLocalName("a").firstOrNull()
                    ?: return@mapNotNull null
                val rawHref = link.attributeLocal("href")
                val reference = EpubPath.splitReference(rawHref)
                val href = EpubPath.resolve(baseHref, rawHref)
                val childList = li.children().firstOrNull { it.localTagName() == "ol" }
                    ?: li.descendantsByLocalName("ol").firstOrNull()
                TocNode(
                    title = link.text().trim().ifEmpty { EpubPath.basename(href) },
                    href = href,
                    fragment = reference.fragment,
                    spineIndex = spineByHref.lookup(href),
                    children = childList?.let { parseNavList(it, baseHref, spineByHref) }.orEmpty(),
                )
            }
    }

    private fun parseNcx(archive: EpubArchive, ncxHref: String, pkg: EpubPackage): List<TocNode> {
        val text = archive.readText(ncxHref) ?: return emptyList()
        val document = parseXml(text)
        val spineByHref = spineIndexMap(pkg.spine)
        val navMap = document.getAllElements().firstOrNull { it.localTagName() == "navmap" }
            ?: return emptyList()
        return parseNcxPoints(navMap.children().filter { it.localTagName() == "navpoint" }, ncxHref, spineByHref)
    }

    private fun parseNcxPoints(
        points: List<Element>,
        baseHref: String,
        spineByHref: Map<String, Int>,
    ): List<TocNode> {
        return points.mapNotNull { point ->
            val content = point.descendantsByLocalName("content").firstOrNull()
                ?: return@mapNotNull null
            val rawHref = content.attributeLocal("src")
            val reference = EpubPath.splitReference(rawHref)
            val href = EpubPath.resolve(baseHref, rawHref)
            val title = point.descendantsByLocalName("text")
                .firstOrNull()?.text()?.trim()
                .orEmpty()
                .ifEmpty { EpubPath.basename(href) }
            val directChildren = point.children().filter { it.localTagName() == "navpoint" }
            val nested = parseNcxPoints(directChildren, baseHref, spineByHref)
            TocNode(
                title = title,
                href = href,
                fragment = reference.fragment,
                spineIndex = spineByHref.lookup(href),
                children = nested,
            )
        }
    }

    private fun spineIndexMap(spine: List<SpineItem>): Map<String, Int> = buildMap {
        spine.forEach { put(it.href, it.index) }
    }

    private fun Map<String, Int>.lookup(href: String): Int? =
        this[href] ?: entries.firstOrNull { it.key.equals(href, ignoreCase = true) }?.value
}

