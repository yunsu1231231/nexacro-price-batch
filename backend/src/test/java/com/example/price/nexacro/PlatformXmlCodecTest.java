package com.example.price.nexacro;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PlatformXmlCodecTest {

    private final PlatformXmlReader reader = new PlatformXmlReader();
    private final PlatformXmlWriter writer = new PlatformXmlWriter();

    private NxData parse(String xml) {
        return reader.read(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }

    /** Shape taken from the Nexacro N v24 "Dataset XML Format" documentation (update row + OrgRow). */
    @Test
    void parsesDocumentedUpdateRowWithOrgRow() {
        NxData d = parse("""
                <?xml version="1.0" encoding="utf-8"?>
                <Root xmlns="http://www.nexacroplatform.com/platform/dataset" ver="4000">
                  <Parameters>
                    <Parameter id="requestId">abc-1</Parameter>
                  </Parameters>
                  <Dataset id="input">
                    <ColumnInfo>
                      <Column id="productId" type="STRING" size="20"/>
                      <Column id="price" type="BIGDECIMAL" size="16"/>
                    </ColumnInfo>
                    <Rows>
                      <Row>
                        <Col id="productId">P000001</Col>
                        <Col id="price">1000</Col>
                      </Row>
                      <Row type="update">
                        <Col id="productId">P000002</Col>
                        <Col id="price">13400</Col>
                        <OrgRow>
                          <Col id="productId">P000002</Col>
                          <Col id="price">13700</Col>
                        </OrgRow>
                      </Row>
                    </Rows>
                  </Dataset>
                </Root>
                """);

        assertThat(d.param("requestId")).isEqualTo("abc-1");
        NxDataset ds = d.dataset("input");
        assertThat(ds.columns()).extracting(NxColumn::id).containsExactly("productId", "price");
        assertThat(ds.rows()).hasSize(2);
        assertThat(ds.rows().get(0).type()).isEqualTo(RowType.NORMAL);
        assertThat(ds.rows().get(0).orgValues()).isNull();
        NxRow upd = ds.rows().get(1);
        assertThat(upd.type()).isEqualTo(RowType.UPDATE);
        assertThat(upd.get("price")).isEqualTo("13400");
        assertThat(upd.getOrg("price")).isEqualTo("13700");
    }

    @Test
    void missingColIsNullAndEmptyColIsEmptyString() {
        NxData d = parse("""
                <Root xmlns="http://www.nexacroplatform.com/platform/dataset">
                  <Dataset id="input">
                    <ColumnInfo><Column id="productId" type="STRING" size="20"/><Column id="price" type="STRING" size="20"/></ColumnInfo>
                    <Rows>
                      <Row type="update"><Col id="productId">P1</Col></Row>
                      <Row type="update"><Col id="productId">P2</Col><Col id="price"></Col></Row>
                    </Rows>
                  </Dataset>
                </Root>""");
        assertThat(d.dataset("input").rows().get(0).get("price")).isNull();
        assertThat(d.dataset("input").rows().get(1).get("price")).isEmpty();
    }

    @Test
    void roundTripPreservesKoreanTextParametersAndRowState() {
        NxDataset ds = new NxDataset("ds_product")
                .column(NxColumn.string("productName", 100))
                .column(NxColumn.bigdecimal("price"))
                .row(new NxRow(RowType.UPDATE, Map.of("productName", "우유 <특가> & 할인", "price", "990"),
                        Map.of("productName", "우유 <특가> & 할인", "price", "1000")));
        NxData out = new NxData().param(NxData.ERROR_CODE, 0).param(NxData.ERROR_MSG, "OK").dataset(ds);

        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        writer.write(out, bos);
        String xml = bos.toString(StandardCharsets.UTF_8);
        assertThat(xml).contains("xmlns=\"" + PlatformXmlWriter.NS + "\"").contains("<Row type=\"update\">");

        NxData back = parse(xml);
        assertThat(back.param(NxData.ERROR_CODE)).isEqualTo("0");
        NxRow r = back.dataset("ds_product").rows().get(0);
        assertThat(r.type()).isEqualTo(RowType.UPDATE);
        assertThat(r.get("productName")).isEqualTo("우유 <특가> & 할인");
        assertThat(r.getOrg("price")).isEqualTo("1000");
    }

    @Test
    void rejectsExternalEntities() {
        String xxe = """
                <?xml version="1.0"?>
                <!DOCTYPE Root [<!ENTITY x SYSTEM "file:///c:/windows/win.ini">]>
                <Root><Parameters><Parameter id="a">&x;</Parameter></Parameters></Root>""";
        assertThatThrownBy(() -> parse(xxe)).isInstanceOf(PlatformXmlException.class);
    }

    @Test
    void rejectsUnknownRowType() {
        assertThatThrownBy(() -> parse("""
                <Root><Dataset id="d"><ColumnInfo/><Rows><Row type="bogus"/></Rows></Dataset></Root>"""))
                .isInstanceOf(PlatformXmlException.class);
    }
}
